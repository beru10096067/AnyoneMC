// 公式サーバー 1.20.1 の地形計算（doFill）を GPU の結果に差し替える JVMTI エージェント。
// 使い方: -agentpath:libterrain.so=terrain.jar
// 途中で何が失敗しても、サーバーは元の計算のまま動く。
#include <condition_variable>
#include <map>
#include <memory>
#include <mutex>
#include <jvmti.h>
#include <stdlib.h>
#include "terrain.h"

// ---------------- 地形の用意 ----------------
// 8×8チャンクを1つの区画としてまとめて計算し、使われるまで詰めて持つ。
namespace {
constexpr int SEC=24,KEEP=48;
struct Region{
 int64_t x,z;int state=0;uint64_t used=0,tick=0;Tab tab; // state 0 計算中 1 完成 -1 失敗
 struct Sec{int8_t one;uint32_t at;};Sec sec[64][SEC];std::vector<uint8_t> data; // one>=0 なら全部同じ種類
};
std::mutex m;std::condition_variable cv;std::map<std::pair<int64_t,int64_t>,std::shared_ptr<Region>> regions;
uint64_t clockTick=0;bool slotBusy[2];Gpu gpu;std::mutex queue;bool ready=false,dead=false;std::string why;
uint64_t rootLo,rootHi;double gpuSec=0;int gpuCount=0;

void pack(Region&r,const uint8_t*o){
 r.data.reserve(1<<20);
 for(int c=0;c<64;c++){const uint8_t*b=o+(c>>3)*16*128+(c&7)*16;
  for(int s=0;s<SEC;s++,b+=16*128*128){
   uint64_t v[2];uint8_t f=b[0];memset(v,f,16);bool same=true;
   for(int y=0;y<16&&same;y++)for(int x=0;x<16;x++)if(memcmp(b+(y*128+x)*128,v,16)){same=false;break;}
   if(same&&f!=4){r.sec[c][s]={(int8_t)f,0};continue;}
   size_t at=r.data.size();r.data.resize(at+2048);uint8_t*d=&r.data[at];r.sec[c][s]={-1,(uint32_t)at};
   for(int y=0;y<16;y++)for(int x=0;x<16;x++,d+=8){const uint8_t*q=b+(y*128+x)*128;for(int i=0;i<8;i++)d[i]=q[i*2]|q[i*2+1]<<4;}}}
}
std::shared_ptr<Region> region(int64_t rx,int64_t rz){
 std::unique_lock<std::mutex> l(m);auto key=std::make_pair(rx,rz);
 auto it=regions.find(key);
 if(it!=regions.end()){auto r=it->second;cv.wait(l,[&]{return r->state!=0;});r->tick=++clockTick;return r->state>0?r:nullptr;}
 if(dead)return nullptr;
 auto r=std::make_shared<Region>();r->x=rx*128;r->z=rz*128;regions[key]=r;
 int i;cv.wait(l,[&]{return !slotBusy[0]||!slotBusy[1];});i=slotBusy[0]?1:0;slotBusy[i]=true;l.unlock();
 double t0=now();makeTab(r->tab,r->x,r->z);bool ok;const uint8_t*p=nullptr;
 {std::lock_guard<std::mutex> q(queue);ok=gpu.submit(i,r->tab);}
 ok=ok&&gpu.wait(i,p);if(ok)pack(*r,p);
 l.lock();slotBusy[i]=false;r->state=ok?1:-1;r->tick=++clockTick;gpuSec+=now()-t0;gpuCount++;
 if(!ok){dead=true;why=gpu.err;regions.erase(key);}
 while(regions.size()>KEEP){auto o=regions.end();for(auto j=regions.begin();j!=regions.end();++j)if(j->second->state>0&&j->second!=r&&(o==regions.end()||j->second->tick<o->second->tick))o=j;if(o==regions.end())break;regions.erase(o);}
 cv.notify_all();return ok?r:nullptr;}

// 鉱脈の候補を、公式と同じ乱数と倍精度の計算で石・鉱石・まわりの岩に決める
struct Vein{
 Kern k{false};std::vector<double> memo;int64_t ox,oz;int bx,bz;
 void begin(const Region&r,int lx,int lz){k.tab=r.tab;ox=r.x;oz=r.z;bx=lx;bz=lz;memo.assign(5*5*GY,NAN);}
 double corner(int i,int j,int y){double&v=memo[(i*5+j)*GY+y];if(std::isnan(v))v=k.corner5(bx+i*4,y*8-64,bz+j*4,0);return v;}
 // 4 銅鉱石 5 銅の原石ブロック 6 花崗岩 / 7 深層鉄鉱石 12 鉄の原石ブロック 13 凝灰岩
 int at(int x,int yy,int z){
  Rng r((uint64_t)posSeed(ox+bx+x,yy-64,oz+bz+z)^ORE.lo,ORE.hi);
  if(r.nextFloat()>0.7f)return 1;
  int i=x>>2,j=z>>2,h=yy>>3;double u=(x&3)/4.0,v=(yy&7)/8.0,w=(z&3)/4.0;
  auto e=[&](int a,int b){double p=corner(i+a,j+b,h);return p+v*(corner(i+a,j+b,h+1)-p);};
  double a=e(0,0),b=e(1,0),c=e(0,1),d=e(1,1),f=a+u*(b-a),g=c+u*(d-c),t=f+w*(g-f);
  double q=(std::fabs(t)-0.4000000059604645)/(0.6000000238418579-0.4000000059604645),lim=q<0?0.10000000149011612:q>1?0.30000001192092896:0.10000000149011612+q*(0.30000001192092896-0.10000000149011612);
  bool cu=t>0;
  if((double)r.nextFloat()<lim&&k.noise(N_GAP,bx+x,yy-64,bz+z,0,0)>-0.30000001192092896)return r.nextFloat()<0.02f?(cu?5:12):(cu?4:7);
  return cu?6:13;}
};
// out は [区画][y][x][z] に1バイトずつ。head は区画ごとに、全部同じ種類ならその種類、混ざっていれば -1
bool take(int cx,int cz,uint8_t*out,int8_t*head){
 int64_t rx=cx>>3,rz=cz>>3;auto r=region(rx,rz);if(!r)return false;
 int c=(cx&7)<<3|(cz&7);thread_local std::unique_ptr<Vein> vein;bool begun=false;
 for(int s=0;s<SEC;s++){auto&q=r->sec[c][s];head[s]=q.one;if(q.one>=0)continue;
  const uint8_t*d=&r->data[q.at];uint8_t*o=out+s*4096;
  for(int i=0;i<2048;i++){o[i*2]=d[i]&15;o[i*2+1]=d[i]>>4;}
  if(!memchr(o,4,4096))continue;
  if(!begun){if(!vein)vein.reset(new Vein);vein->begin(*r,(cx&7)*16,(cz&7)*16);begun=true;}
  for(int i=0;i<4096;i++)if(o[i]==4)o[i]=vein->at(i>>4&15,s*16+(i>>8),i&15);}
 std::lock_guard<std::mutex> l(m);r->used|=1ull<<c;if(!~r->used)regions.erase({rx,rz});
 return true;}

// ---------------- Java とのつなぎ ----------------
jvmtiEnv*ti;std::string jar;jclass patcher;jmethodID patch;
bool failed(JNIEnv*e){if(!e->ExceptionCheck())return false;e->ExceptionDescribe();e->ExceptionClear();return true;}

jstring JNICALL jInit(JNIEnv*e,jclass,jlong lo,jlong hi){
 std::lock_guard<std::mutex> l(m);
 if(ready)return (uint64_t)lo==rootLo&&(uint64_t)hi==rootHi?nullptr:e->NewStringUTF("別の種のワールドです");
 rootLo=lo;rootHi=hi;setRoot(lo,hi);if(!gpu.init()){dead=true;return e->NewStringUTF(gpu.err.c_str());}
 ready=true;return nullptr;}
jstring JNICALL jInfo(JNIEnv*e,jclass){std::lock_guard<std::mutex> l(m);char b[512];snprintf(b,sizeof b,"%s 区画%d個 平均%.1fミリ秒 %s",gpu.pr.deviceName,gpuCount,gpuCount?gpuSec*1000/gpuCount:0,why.c_str());return e->NewStringUTF(b);}
jboolean JNICALL jTake(JNIEnv*e,jclass,jint cx,jint cz,jbyteArray out,jbyteArray head){
 thread_local std::vector<uint8_t> o(SEC*4096);int8_t h[SEC];if(!take(cx,cz,o.data(),h))return JNI_FALSE;
 for(int s=0;s<SEC;s++)if(h[s]<0)e->SetByteArrayRegion(out,s*4096,4096,(jbyte*)&o[s*4096]);
 e->SetByteArrayRegion(head,0,SEC,(jbyte*)h);return JNI_TRUE;}
const JNINativeMethod NATIVES[]={
 {(char*)"init",(char*)"(JJ)Ljava/lang/String;",(void*)jInit},{(char*)"info",(char*)"()Ljava/lang/String;",(void*)jInfo},{(char*)"take",(char*)"(II[B[B)Z",(void*)jTake}};

// 書き換え役はサーバーとは別のクラスローダーに置き、サーバーや Mod が持つ ASM と混ざらないようにする
jclass loadPatcher(JNIEnv*e){
 jclass file=e->FindClass("java/io/File"),uri=e->FindClass("java/net/URI"),url=e->FindClass("java/net/URL"),urls=e->FindClass("java/net/URLClassLoader"),cl=e->FindClass("java/lang/ClassLoader");
 if(!file||!uri||!url||!urls||!cl)return nullptr;
 jobject f=e->NewObject(file,e->GetMethodID(file,"<init>","(Ljava/lang/String;)V"),e->NewStringUTF(jar.c_str()));if(!f)return nullptr;
 jobject u=e->CallObjectMethod(f,e->GetMethodID(file,"toURI","()Ljava/net/URI;"));if(e->ExceptionCheck())return nullptr;
 u=e->CallObjectMethod(u,e->GetMethodID(uri,"toURL","()Ljava/net/URL;"));if(e->ExceptionCheck())return nullptr;
 jobjectArray all=e->NewObjectArray(1,url,u);jobject parent=e->CallStaticObjectMethod(cl,e->GetStaticMethodID(cl,"getPlatformClassLoader","()Ljava/lang/ClassLoader;"));if(!all||e->ExceptionCheck())return nullptr;
 jobject l=e->NewObject(urls,e->GetMethodID(urls,"<init>","([Ljava/net/URL;Ljava/lang/ClassLoader;)V"),all,parent);if(!l)return nullptr;
 return (jclass)e->CallObjectMethod(l,e->GetMethodID(cl,"loadClass","(Ljava/lang/String;)Ljava/lang/Class;"),e->NewStringUTF("terrain.Patcher"));}
jclass defineHook(JNIEnv*e,jobject loader){
 auto a=(jbyteArray)e->CallStaticObjectMethod(patcher,e->GetStaticMethodID(patcher,"hook","()[B"));if(e->ExceptionCheck()||!a)return nullptr;
 jsize n=e->GetArrayLength(a);std::vector<jbyte> b(n);e->GetByteArrayRegion(a,0,n,b.data());
 jclass k=e->DefineClass("AnyoneTerrain",loader,b.data(),n);if(!k||e->RegisterNatives(k,NATIVES,3))return nullptr;return k;}
void JNICALL onClass(jvmtiEnv*,JNIEnv*e,jclass,jobject loader,const char*name,jobject,jint len,const unsigned char*data,jint*nl,unsigned char**nd){
 if(!loader||!name||!patcher||strcmp(name,"dhn"))return;
 if(e->PushLocalFrame(32)){failed(e);return;}
 jbyteArray in=e->NewByteArray(len);if(in){e->SetByteArrayRegion(in,0,len,(const jbyte*)data);
  auto o=(jbyteArray)e->CallStaticObjectMethod(patcher,patch,in);unsigned char*b;
  if(!failed(e)&&o&&defineHook(e,loader)&&!failed(e)){jsize n=e->GetArrayLength(o);if(ti->Allocate(n,&b)==JVMTI_ERROR_NONE){e->GetByteArrayRegion(o,0,n,(jbyte*)b);*nl=n;*nd=b;}}}
 failed(e);e->PopLocalFrame(nullptr);}
void JNICALL onInit(jvmtiEnv*,JNIEnv*e,jthread){
 if(e->PushLocalFrame(32)){failed(e);return;}
 jclass k=loadPatcher(e);
 if(!failed(e)&&k&&(patch=e->GetStaticMethodID(k,"patch","([B)[B"))){patcher=(jclass)e->NewGlobalRef(k);ti->SetEventNotificationMode(JVMTI_ENABLE,JVMTI_EVENT_CLASS_FILE_LOAD_HOOK,nullptr);}
 failed(e);e->PopLocalFrame(nullptr);}
}
// 失敗しても JNI_OK を返す。エラーを返すと JVM が起動しない
extern "C" JNIEXPORT jint JNICALL Agent_OnLoad(JavaVM*vm,char*options,void*){
 if(!options||!*options)return JNI_OK;
 jar=options;if(vm->GetEnv((void**)&ti,JVMTI_VERSION_11)!=JNI_OK)return JNI_OK;
 jvmtiEventCallbacks cb;memset(&cb,0,sizeof cb);cb.VMInit=onInit;cb.ClassFileLoadHook=onClass;
 if(ti->SetEventCallbacks(&cb,sizeof cb)==JVMTI_ERROR_NONE)ti->SetEventNotificationMode(JVMTI_ENABLE,JVMTI_EVENT_VM_INIT,nullptr);
 return JNI_OK;}
