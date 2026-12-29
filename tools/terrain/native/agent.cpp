// Minecraft のサーバー（公式・Fabric・Forge・NeoForge。版は versions.txt）の地形計算（doFill）を差し替える JVMTI エージェント。
// 使い方: -agentpath:libterrain.so=terrain.jar,1.20.1（GPU）  -agentpath:libterrain.so=terrain.jar,1.20.1,cpu（同じ計算をCPUで行う）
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
constexpr int SEC=24,KEEP=32;
// CPUで計算するときの1区画。待っているスレッドも part を分け合って手伝う
struct Work{
 std::shared_ptr<Grid> grid{new Grid};std::vector<uint8_t> out=std::vector<uint8_t>(OUT_WORDS*4);
 std::mutex m;std::condition_variable cv;int stage=0,next=0,left=Kern::parts(0);
 void help(){
  Kern k(grid);std::unique_lock<std::mutex> l(m);
  while(stage<Kern::STAGES){
   if(next>=Kern::parts(stage)){cv.wait(l);continue;}
   int s=stage,i=next++;l.unlock();k.part(s,i,out.data());l.lock();
   if(!--left){next=0;if(++stage<Kern::STAGES)left=Kern::parts(stage);cv.notify_all();}}}
};
struct Region{
 int64_t x,z;int state=0;uint64_t used=0,tick=0;Tab tab;std::shared_ptr<Work> work; // state 0 計算中 1 完成
 struct Sec{int8_t one;uint32_t at;};Sec sec[64][SEC];std::vector<uint8_t> data; // one>=0 なら全部同じ種類
};
std::mutex m;std::condition_variable cv;std::map<std::pair<int64_t,int64_t>,std::shared_ptr<Region>> regions;
uint64_t clockTick=0;bool slotBusy[2];Gpu gpu;std::mutex queue;bool ready=false,onCpu=false;std::string why;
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
 if(it!=regions.end()){auto r=it->second;while(!r->state)if(auto w=r->work){l.unlock();w->help();l.lock();if(!r->state)cv.wait(l,[&]{return r->state;});}else cv.wait(l,[&]{return r->state||r->work;});r->tick=++clockTick;return r;}
 auto r=std::make_shared<Region>();r->x=rx*128;r->z=rz*128;regions[key]=r;bool ok=false;double t0=0;
 if(!onCpu){
  int i;cv.wait(l,[&]{return !slotBusy[0]||!slotBusy[1];});i=slotBusy[0]?1:0;slotBusy[i]=true;l.unlock();
  t0=now();makeTab(r->tab,r->x,r->z);const uint8_t*p=nullptr;std::string err="wait";
  {std::lock_guard<std::mutex> q(queue);ok=gpu.submit(i,r->tab);if(!ok)err=gpu.err;}
  ok=ok&&gpu.wait(i,p);if(ok)pack(*r,p);
  l.lock();slotBusy[i]=false;if(!ok&&!onCpu){onCpu=true;why=err;}} // GPUが止まったら、以後はCPUで続ける
 if(!ok){
  l.unlock();t0=now();auto w=std::make_shared<Work>();makeTab(r->tab,r->x,r->z);w->grid->tab=r->tab;
  l.lock();r->work=w;cv.notify_all();l.unlock();w->help();pack(*r,w->out.data());l.lock();r->work=nullptr;}
 r->state=1;r->tick=++clockTick;gpuSec+=now()-t0;gpuCount++;
 while(regions.size()>KEEP){auto o=regions.end();for(auto j=regions.begin();j!=regions.end();++j)if(j->second->state>0&&j->second!=r&&(o==regions.end()||j->second->tick<o->second->tick))o=j;if(o==regions.end())break;regions.erase(o);}
 cv.notify_all();return r;}

// 鉱脈の候補を、公式と同じ乱数と倍精度の計算で石・鉱石・まわりの岩に決める
struct Vein{
 Kern k{false};std::vector<double> memo;int64_t ox,oz;int bx,bz;
 void begin(const Region&r,int lx,int lz){k.g->tab=r.tab;ox=r.x;oz=r.z;bx=lx;bz=lz;memo.assign(5*5*GY,NAN);}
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
void take(int cx,int cz,uint8_t*out,int8_t*head){
 int64_t rx=cx>>3,rz=cz>>3;auto r=region(rx,rz);
 int c=(cx&7)<<3|(cz&7);thread_local std::unique_ptr<Vein> vein;bool begun=false;
 for(int s=0;s<SEC;s++){auto&q=r->sec[c][s];head[s]=q.one;if(q.one>=0)continue;
  const uint8_t*d=&r->data[q.at];uint8_t*o=out+s*4096;
  for(int i=0;i<2048;i++){o[i*2]=d[i]&15;o[i*2+1]=d[i]>>4;}
  if(!memchr(o,4,4096))continue;
  if(!begun){if(!vein)vein.reset(new Vein);vein->begin(*r,(cx&7)*16,(cz&7)*16);begun=true;}
  for(int i=0;i<4096;i++)if(o[i]==4)o[i]=vein->at(i>>4&15,s*16+(i>>8),i&15);}
 std::lock_guard<std::mutex> l(m);r->used|=1ull<<c;if(!~r->used)regions.erase({rx,rz});}

// ---------------- Java とのつなぎ ----------------
jvmtiEnv*ti;std::string jar,version;std::vector<std::string> targets;jclass patcher;jmethodID patch;
bool failed(JNIEnv*e){if(!e->ExceptionCheck())return false;e->ExceptionDescribe();e->ExceptionClear();return true;}

jstring JNICALL jInit(JNIEnv*e,jclass,jlong lo,jlong hi){
 std::lock_guard<std::mutex> l(m);
 if(ready)return (uint64_t)lo==rootLo&&(uint64_t)hi==rootHi?nullptr:e->NewStringUTF("seed");
 rootLo=lo;rootHi=hi;setRoot(lo,hi);if(!onCpu&&!gpu.init()){onCpu=true;why=gpu.err;}
 ready=true;return nullptr;}
// 「gpu か cpu,名前,区画の数,1区画の平均ミリ秒,GPUをやめた理由」
jstring JNICALL jInfo(JNIEnv*e,jclass){std::lock_guard<std::mutex> l(m);char b[600];std::string n=onCpu?"C++":gpu.pr.deviceName;for(auto*t:{&why,&n})for(char&c:*t)if(c==','||(unsigned char)c<32)c=' ';
 snprintf(b,sizeof b,"%s,%.200s,%d,%.1f,%.200s",onCpu?"cpu":"gpu",n.c_str(),gpuCount,gpuCount?gpuSec*1000/gpuCount:0,why.c_str());return e->NewStringUTF(b);}
void JNICALL jTake(JNIEnv*e,jclass,jint cx,jint cz,jbyteArray out,jbyteArray head){
 thread_local std::vector<uint8_t> o(SEC*4096);int8_t h[SEC];take(cx,cz,o.data(),h);
 for(int s=0;s<SEC;s++)if(h[s]<0)e->SetByteArrayRegion(out,s*4096,4096,(jbyte*)&o[s*4096]);
 e->SetByteArrayRegion(head,0,SEC,(jbyte*)h);}
const JNINativeMethod NATIVES[]={
 {(char*)"init",(char*)"(JJ)Ljava/lang/String;",(void*)jInit},{(char*)"info",(char*)"()Ljava/lang/String;",(void*)jInfo},{(char*)"take",(char*)"(II[B[B)V",(void*)jTake}};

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
// 差し替え用のクラスを、書き換える相手と同じパッケージに置く。最後の1つが本体
jclass defineHook(JNIEnv*e,jobject loader){
 auto all=(jobjectArray)e->CallStaticObjectMethod(patcher,e->GetStaticMethodID(patcher,"hook","()[[B"));if(e->ExceptionCheck()||!all)return nullptr;
 jclass k=nullptr;for(int i=0,c=e->GetArrayLength(all);i<c;i++){
 auto a=(jbyteArray)e->GetObjectArrayElement(all,i);
 jsize n=e->GetArrayLength(a);std::vector<jbyte> b(n);e->GetByteArrayRegion(a,0,n,b.data());
 k=e->DefineClass(nullptr,loader,b.data(),n);if(!k)return nullptr;}
 return e->RegisterNatives(k,NATIVES,3)?nullptr:k;}
void JNICALL onClass(jvmtiEnv*,JNIEnv*e,jclass,jobject loader,const char*name,jobject,jint len,const unsigned char*data,jint*nl,unsigned char**nd){
 if(!loader||!name||!patcher||std::none_of(targets.begin(),targets.end(),[&](const std::string&t){return t==name;}))return;
 if(e->PushLocalFrame(32)){failed(e);return;}
 jbyteArray in=e->NewByteArray(len);jstring target=e->NewStringUTF(name);if(in&&target){e->SetByteArrayRegion(in,0,len,(const jbyte*)data);
  auto o=(jbyteArray)e->CallStaticObjectMethod(patcher,patch,target,in);unsigned char*b;
  if(!failed(e)&&o&&defineHook(e,loader)&&!failed(e)){jsize n=e->GetArrayLength(o);if(ti->Allocate(n,&b)==JVMTI_ERROR_NONE){e->GetByteArrayRegion(o,0,n,(jbyte*)b);*nl=n;*nd=b;}}}
 failed(e);e->PopLocalFrame(nullptr);}
// 書き換える相手の名前は環境（公式、Fabric、Forge）で違う。知らない版なら false
bool names(JNIEnv*e,jclass k){
 auto s=(jstring)e->CallStaticObjectMethod(k,e->GetStaticMethodID(k,"targets","(Ljava/lang/String;)Ljava/lang/String;"),e->NewStringUTF(version.c_str()));if(failed(e)||!s)return false;
 const char*c=e->GetStringUTFChars(s,nullptr);if(!c)return false;
 for(const char*p=c;;){const char*q=strchr(p,',');targets.emplace_back(p,q?q-p:strlen(p));if(!q)break;p=q+1;}
 e->ReleaseStringUTFChars(s,c);return true;}
void JNICALL onInit(jvmtiEnv*,JNIEnv*e,jthread){
 if(e->PushLocalFrame(32)){failed(e);return;}
 jclass k=loadPatcher(e);
 if(!failed(e)&&k&&(patch=e->GetStaticMethodID(k,"patch","(Ljava/lang/String;[B)[B"))&&names(e,k)){patcher=(jclass)e->NewGlobalRef(k);ti->SetEventNotificationMode(JVMTI_ENABLE,JVMTI_EVENT_CLASS_FILE_LOAD_HOOK,nullptr);}
 failed(e);e->PopLocalFrame(nullptr);}
// 1.21.2 と 1.21.9 で、あとで流れを計算する液体の選び方が変わった（26.x は 1.21.9 と同じ）
int flowRule(const std::string&v){int a=0,b=0,c=0;sscanf(v.c_str(),"%d.%d.%d",&a,&b,&c);if(a>1)return 12;return b<21||(b==21&&c<2)?0:c<9?4:12;}
}
// 失敗しても JNI_OK を返す。エラーを返すと JVM が起動しない
extern "C" JNIEXPORT jint JNICALL Agent_OnLoad(JavaVM*vm,char*options,void*){
 if(!options||!*options)return JNI_OK;
 jar=options;size_t c=jar.rfind(',');if(c!=std::string::npos&&jar.substr(c)==",cpu"){onCpu=true;jar.resize(c);}
 c=jar.rfind(',');if(c==std::string::npos)return JNI_OK;version=jar.substr(c+1);jar.resize(c);
 RULE=flowRule(version);
 if(vm->GetEnv((void**)&ti,JVMTI_VERSION_11)!=JNI_OK)return JNI_OK;
 jvmtiEventCallbacks cb;memset(&cb,0,sizeof cb);cb.VMInit=onInit;cb.ClassFileLoadHook=onClass;
 if(ti->SetEventCallbacks(&cb,sizeof cb)==JVMTI_ERROR_NONE)ti->SetEventNotificationMode(JVMTI_ENABLE,JVMTI_EVENT_VM_INIT,nullptr);
 return JNI_OK;}
