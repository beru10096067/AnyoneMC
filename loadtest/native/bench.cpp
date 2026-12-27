// Terrain-noise benchmark: Minecraft 1.20.1 overworld noise stage, CPU (double) vs Vulkan (float).
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <cmath>
#include <vector>
#include <thread>
#include <atomic>
#include <chrono>
#include <algorithm>
#include <string>
#include <dlfcn.h>
#include <sys/resource.h>
#include <unistd.h>
#include <sched.h>
#include <errno.h>
#include <fcntl.h>
#include <sys/stat.h>
#define VK_NO_PROTOTYPES
#include <vulkan/vulkan.h>
#include "gen_defs.h"
#include "layout.h"
#include "gen_tables.h"
#include "gen_spv.h"
static double now(){return std::chrono::duration<double>(std::chrono::steady_clock::now().time_since_epoch()).count();}
static double cpuSec(){rusage r;getrusage(RUSAGE_SELF,&r);return r.ru_utime.tv_sec+r.ru_stime.tv_sec+(r.ru_utime.tv_usec+r.ru_stime.tv_usec)*1e-6;}
static FILE*out=stdout;
static int64_t fl(int64_t a,int64_t b){int64_t q=a/b;return q*b>a?q-1:q;}
struct Tab{int oi[NOCT][4];double of[NOCT][8];int aqp[NAQ];};
static uint64_t rl(uint64_t x,int k){return x<<k|x>>(64-k);}
static void makeTab(Tab&t,int64_t ox,int64_t oz){
 for(int i=0;i<NOCT;i++){const Oct&o=OCT[i];double org[4]={(double)ox,0,(double)oz,0};
  double s[3]={o.sx,o.sy,o.sz},d[3]={o.dx,o.dy,o.dz};int a[3]={o.ax,o.ay,o.az};t.oi[i][0]=o.p;
  for(int k=0;k<3;k++){double w=a[k]<0?0:org[a[k]]/d[k];double v=PO[o.p][k]+w*s[k];double f=floor(v);t.oi[i][1+k]=(int)(((int64_t)f)&255);t.of[i][4+k-0]=v-f;t.of[i][k]=s[k];}
  t.of[i][3]=o.amp;t.of[i][7]=o.k;}
 int64_t bx=ox/16,bz=oz/16;
 for(int l=0;l<AQN;l++)for(int n=0;n<AQN;n++)for(int m=0;m<AQH;m++){int64_t x=bx+l-1,y=m-7,z=bz+n-1;
  int64_t q=(int64_t)(int32_t)((uint32_t)(int32_t)x*3129871u)^(int64_t)((uint64_t)z*116129781ull)^y;uint64_t u=q;u=u*u*42317861ull+u*11ull;q=(int64_t)u>>16;
  uint64_t lo=(uint64_t)q^AQLO,hi=AQHI;auto nx=[&](uint32_t b){for(;;){uint64_t L=lo,H=hi,r=rl(L+H,17)+L;H^=L;lo=rl(L,49)^H^(H<<21);hi=rl(H,28);
   uint64_t mm=(uint64_t)(uint32_t)r*b;uint32_t k=(uint32_t)mm;if(k<b&&k<(0u-b)%b)continue;return (int)(mm>>32);}};
  int a=nx(10),b=nx(9),c=nx(10);t.aqp[(l*AQN+n)*AQH+m]=a|b<<4|c<<8;}}
#define real double
#define FEPS 1.0000000116860974e-07
struct Kern{
 Tab tab;double col[NCOL][4];int psl[NCOL],aqs[NAQ];std::vector<double> cor;double NV[NUSE];bool bh;double bv;
 Kern():cor(NCOR*8){}
 static double floor(double x){return __builtin_floor(x);}
 static double abs(double x){return __builtin_fabs(x);} static int abs(int x){return x<0?-x:x;}
 static double min(double a,double b){return a<b?a:b;} static int min(int a,int b){return a<b?a:b;}
 static double max(double a,double b){return a>b?a:b;}
 static double clamp(double x,double a,double b){return x<a?a:x>b?b:x;}
 static int PM(int p,int i){return PERM8[p][i&255];}
 void barrierReset(){bh=false;} double barrierNoise(int x,int y,int z){if(!bh){bv=noise(N_BARRIER,x,y,z,0,0);bh=true;}return bv;}
#define OI(o,k) tab.oi[o][k]
#define OF(o,k) tab.of[o][k]
#define AQP(c) tab.aqp[c]
#define PSL(c) psl[c]
#define AQS(c) aqs[c]
#define COL(o,k) col[o][k]
 static constexpr int NVT[NVN]={NVTAB};static constexpr int US[NUSE]={USTAB};static constexpr int UE[NUSE]={UETAB};
#include "gen_kern.inc"
 static double tri(const double*c,int ch,double u,double v,double w){const int a=GY*8,b=GX*GY*8;c+=ch;
  double p=c[0]+v*(c[8]-c[0]),q=c[b]+v*(c[b+8]-c[b]),r=c[a]+v*(c[a+8]-c[a]),s=c[a+b]+v*(c[a+b+8]-c[a+b]);double e=p+u*(q-p),f=r+u*(s-r);return e+w*(f-e);}
 void run(int64_t ox,int64_t oz,uint8_t*o){
  makeTab(tab,ox,oz);
  for(int i=0;i<CN;i++)for(int j=0;j<CN;j++){int c=i*CN+j;columnEval((i-CMARG)*4,(j-CMARG)*4,c);psl[c]=surfaceEval(c);}
  for(int i=0;i<GX;i++)for(int j=0;j<GX;j++){int c=(i+CMARG)*CN+j+CMARG;double x=i*4,z=j*4;for(int k=0;k<GY;k++){double y=k*8-64;double*d=&cor[((i*GX+j)*GY+k)*8];
   d[0]=corner0(x,y,z,c);d[1]=corner1(x,y,z,c);d[2]=corner2(x,y,z,c);d[3]=corner3(x,y,z,c);d[4]=corner4(x,y,z,c);d[5]=corner5(x,y,z,c);d[6]=corner6(x,y,z,c);d[7]=corner7(x,y,z,c);}}
  for(int c=0;c<NAQ;c++){int l=c/(AQN*AQH)-1,n=(c/AQH)%AQN-1,m=c%AQH-7,q=tab.aqp[c];aqs[c]=aquiferStatus(l*16+(q&15),m*12+(q>>4&15),n*16+(q>>8&15));}
  for(int i=0;i<32;i++)for(int j=0;j<32;j++)for(int yy=383;yy>=0;yy--){const double*c=&cor[((i*GX+j)*GY+(yy>>3))*8];int y=yy-64;double v=(yy&7)/8.0;
   for(int a=0;a<4;a++)for(int b=0;b<4;b++){double u=a/4.0,w=b/4.0;double d=squeezeD(tri(c,0,u,v,w));
    if(tri(c,1,u,v,w)>=0)d=min(d,tri(c,2,u,v,w)+1.5*max(abs(tri(c,3,u,v,w)),abs(tri(c,4,u,v,w))));
    int s=substance(i*4+a,y,j*4+b,d);
    if(s==1&&y<=50&&y>=-60&&veinEdge(y,tri(c,5,u,v,w))>=0.4&&max(abs(tri(c,6,u,v,w)),abs(tri(c,7,u,v,w)))<0.08)s=4;
    o[(yy*128+i*4+a)*128+j*4+b]=s;}}}
};
constexpr int Kern::NVT[],Kern::US[],Kern::UE[];
#undef real
// ---------------- Vulkan ----------------
#define VF(X) X(vkDestroyInstance)X(vkEnumeratePhysicalDevices)X(vkGetPhysicalDeviceProperties)X(vkGetPhysicalDeviceFeatures)X(vkGetPhysicalDeviceQueueFamilyProperties)X(vkGetPhysicalDeviceMemoryProperties)X(vkCreateDevice)X(vkGetDeviceQueue)X(vkCreateBuffer)X(vkGetBufferMemoryRequirements)X(vkAllocateMemory)X(vkBindBufferMemory)X(vkMapMemory)X(vkInvalidateMappedMemoryRanges)X(vkFlushMappedMemoryRanges)X(vkCreateDescriptorSetLayout)X(vkCreatePipelineLayout)X(vkCreateShaderModule)X(vkCreateComputePipelines)X(vkCreateDescriptorPool)X(vkAllocateDescriptorSets)X(vkUpdateDescriptorSets)X(vkCreateCommandPool)X(vkAllocateCommandBuffers)X(vkBeginCommandBuffer)X(vkEndCommandBuffer)X(vkCmdBindPipeline)X(vkCmdBindDescriptorSets)X(vkCmdPushConstants)X(vkCmdDispatch)X(vkCmdPipelineBarrier)X(vkQueueSubmit)X(vkCreateFence)X(vkWaitForFences)X(vkResetFences)
#define X(n) static PFN_##n n;
VF(X)
#undef X
#define CK(e) do{VkResult r_=(e);if(r_!=VK_SUCCESS){char b_[200];snprintf(b_,200,"%.80s = %d",#e,(int)r_);err=b_;return false;}}while(0)
struct Gpu{
 std::string err;VkInstance in;VkPhysicalDevice pd;VkDevice dev;VkQueue q;VkPhysicalDeviceProperties pr;VkPhysicalDeviceMemoryProperties mp;VkPhysicalDeviceFeatures ft;double compile=0;
 struct Buf{VkBuffer b;VkDeviceMemory m;void*p;bool coh;};
 struct Slot{Buf t,w,o;VkDescriptorSet ds;VkCommandBuffer cb;VkFence f;};Slot s[2];VkPipelineLayout pl;VkPipeline pp[4];
 bool mk(Buf&b,size_t n,bool host,bool cached){
  VkBufferCreateInfo ci{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO};ci.size=n;ci.usage=VK_BUFFER_USAGE_STORAGE_BUFFER_BIT;CK(vkCreateBuffer(dev,&ci,0,&b.b));
  VkMemoryRequirements r;vkGetBufferMemoryRequirements(dev,b.b,&r);int best=-1,bs=-1;
  for(uint32_t i=0;i<mp.memoryTypeCount;i++)if(r.memoryTypeBits>>i&1){auto f=mp.memoryTypes[i].propertyFlags;if(f&VK_MEMORY_PROPERTY_PROTECTED_BIT)continue;if(host&&!(f&VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT))continue;
   int c=(f&VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT?1:0)+(cached&&(f&VK_MEMORY_PROPERTY_HOST_CACHED_BIT)?4:0)+(host&&(f&VK_MEMORY_PROPERTY_HOST_COHERENT_BIT)?2:0);if(c>bs){bs=c;best=i;}}
  if(best<0){err="no memory type";return false;}
  VkMemoryAllocateInfo ai{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};ai.allocationSize=r.size;ai.memoryTypeIndex=best;CK(vkAllocateMemory(dev,&ai,0,&b.m));CK(vkBindBufferMemory(dev,b.b,b.m,0));
  b.coh=mp.memoryTypes[best].propertyFlags&VK_MEMORY_PROPERTY_HOST_COHERENT_BIT;b.p=0;if(host)CK(vkMapMemory(dev,b.m,0,VK_WHOLE_SIZE,0,&b.p));return true;}
 bool init(){
  void*h=dlopen("libvulkan.so",RTLD_NOW);if(!h)h=dlopen("libvulkan.so.1",RTLD_NOW);if(!h){const char*e=dlerror();err=std::string("dlopen: ")+(e?e:"?");return false;}
  auto gp=(PFN_vkGetInstanceProcAddr)dlsym(h,"vkGetInstanceProcAddr");if(!gp){err="no vkGetInstanceProcAddr";return false;}
  auto ci=(PFN_vkCreateInstance)gp(0,"vkCreateInstance");VkApplicationInfo ap{VK_STRUCTURE_TYPE_APPLICATION_INFO};ap.apiVersion=VK_API_VERSION_1_0;
  VkInstanceCreateInfo ic{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};ic.pApplicationInfo=&ap;CK(ci(&ic,0,&in));
#define X(n) n=(PFN_##n)gp(in,#n);if(!n){err="missing " #n;return false;}
  VF(X)
#undef X
  uint32_t n=0;CK(vkEnumeratePhysicalDevices(in,&n,0));if(!n){err="no Vulkan device";return false;}std::vector<VkPhysicalDevice> v(n);VkResult er=vkEnumeratePhysicalDevices(in,&n,v.data());if(er<0||!n){err="enumerate failed";return false;}pd=v[0];
  vkGetPhysicalDeviceProperties(pd,&pr);vkGetPhysicalDeviceMemoryProperties(pd,&mp);vkGetPhysicalDeviceFeatures(pd,&ft);
  vkGetPhysicalDeviceQueueFamilyProperties(pd,&n,0);std::vector<VkQueueFamilyProperties> qf(n);vkGetPhysicalDeviceQueueFamilyProperties(pd,&n,qf.data());
  int qi=-1;for(uint32_t i=0;i<n;i++)if(qf[i].queueFlags&VK_QUEUE_COMPUTE_BIT){qi=i;break;}if(qi<0){err="no compute queue";return false;}
  float one=1;VkDeviceQueueCreateInfo qc{VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO};qc.queueFamilyIndex=qi;qc.queueCount=1;qc.pQueuePriorities=&one;
  VkDeviceCreateInfo dc{VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO};dc.queueCreateInfoCount=1;dc.pQueueCreateInfos=&qc;CK(vkCreateDevice(pd,&dc,0,&dev));vkGetDeviceQueue(dev,qi,0,&q);
  VkDescriptorSetLayoutBinding b[3];for(int i=0;i<3;i++)b[i]={(uint32_t)i,VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,1,VK_SHADER_STAGE_COMPUTE_BIT,0};
  VkDescriptorSetLayoutCreateInfo dl{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO};dl.bindingCount=3;dl.pBindings=b;VkDescriptorSetLayout L;CK(vkCreateDescriptorSetLayout(dev,&dl,0,&L));
  VkPushConstantRange pc{VK_SHADER_STAGE_COMPUTE_BIT,0,4};VkPipelineLayoutCreateInfo pi{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO};pi.setLayoutCount=1;pi.pSetLayouts=&L;pi.pushConstantRangeCount=1;pi.pPushConstantRanges=&pc;CK(vkCreatePipelineLayout(dev,&pi,0,&pl));
  double t0=now();const uint32_t*sp[4]={SPV0,SPV1,SPV2,SPV3};size_t sz[4]={sizeof SPV0,sizeof SPV1,sizeof SPV2,sizeof SPV3};
  for(int i=0;i<4;i++){VkShaderModuleCreateInfo si{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO};si.codeSize=sz[i];si.pCode=sp[i];VkShaderModule m;CK(vkCreateShaderModule(dev,&si,0,&m));
   VkComputePipelineCreateInfo c{VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO};c.stage={VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO,0,0,VK_SHADER_STAGE_COMPUTE_BIT,m,"main",0};c.layout=pl;CK(vkCreateComputePipelines(dev,0,1,&c,0,&pp[i]));}
  compile=now()-t0;
  VkDescriptorPoolSize ps{VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,6};VkDescriptorPoolCreateInfo dp{VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO};dp.maxSets=2;dp.poolSizeCount=1;dp.pPoolSizes=&ps;VkDescriptorPool P;CK(vkCreateDescriptorPool(dev,&dp,0,&P));
  VkCommandPoolCreateInfo cp{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO};cp.queueFamilyIndex=qi;VkCommandPool C;CK(vkCreateCommandPool(dev,&cp,0,&C));
  for(auto&k:s){if(!mk(k.t,T_SIZE*4,true,false)||!mk(k.w,W_SIZE*4,false,false)||!mk(k.o,OUT_WORDS*4,true,true))return false;
   VkDescriptorSetAllocateInfo da{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO};da.descriptorPool=P;da.descriptorSetCount=1;da.pSetLayouts=&L;CK(vkAllocateDescriptorSets(dev,&da,&k.ds));
   VkDescriptorBufferInfo bi[3]={{k.t.b,0,VK_WHOLE_SIZE},{k.w.b,0,VK_WHOLE_SIZE},{k.o.b,0,VK_WHOLE_SIZE}};VkWriteDescriptorSet w[3];for(int i=0;i<3;i++){w[i]={VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET};w[i].dstSet=k.ds;w[i].dstBinding=i;w[i].descriptorCount=1;w[i].descriptorType=VK_DESCRIPTOR_TYPE_STORAGE_BUFFER;w[i].pBufferInfo=&bi[i];}vkUpdateDescriptorSets(dev,3,w,0,0);
   VkCommandBufferAllocateInfo ca{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO};ca.commandPool=C;ca.commandBufferCount=1;CK(vkAllocateCommandBuffers(dev,&ca,&k.cb));
   VkFenceCreateInfo fi{VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};CK(vkCreateFence(dev,&fi,0,&k.f));
   uint32_t*T=(uint32_t*)k.t.p;for(int p=0;p<NPERM;p++)for(int i=0;i<64;i++)T[p*64+i]=PERM8[p][i*4]|PERM8[p][i*4+1]<<8|PERM8[p][i*4+2]<<16|(uint32_t)PERM8[p][i*4+3]<<24;
   VkCommandBufferBeginInfo be{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};CK(vkBeginCommandBuffer(k.cb,&be));vkCmdBindDescriptorSets(k.cb,VK_PIPELINE_BIND_POINT_COMPUTE,pl,0,1,&k.ds,0,0);
   auto bar=[&](VkPipelineStageFlags d,VkAccessFlags a){VkMemoryBarrier m{VK_STRUCTURE_TYPE_MEMORY_BARRIER,0,VK_ACCESS_SHADER_WRITE_BIT,a};vkCmdPipelineBarrier(k.cb,VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,d,0,1,&m,0,0,0,0);};
   auto dis=[&](int p,int base,int x,int y,int z){vkCmdBindPipeline(k.cb,VK_PIPELINE_BIND_POINT_COMPUTE,pp[p]);vkCmdPushConstants(k.cb,pl,VK_SHADER_STAGE_COMPUTE_BIT,0,4,&base);vkCmdDispatch(k.cb,x,y,z);};
   const auto CS=VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT;const auto RD=VK_ACCESS_SHADER_READ_BIT;
   dis(0,0,8,15,1);bar(CS,RD);dis(1,0,9,7,GX);dis(2,0,(NAQ+15)/16,1,1);bar(CS,RD);for(int y=0;y<384;y+=32)dis(3,y,32,4,32);bar(VK_PIPELINE_STAGE_HOST_BIT,VK_ACCESS_HOST_READ_BIT);CK(vkEndCommandBuffer(k.cb));}
  return true;}
 bool submit(int i,int64_t ox,int64_t oz){Slot&k=s[i];static Tab t;makeTab(t,ox,oz);uint32_t*T=(uint32_t*)k.t.p;memcpy(T+T_OI,t.oi,sizeof t.oi);float f[8];for(int o=0;o<NOCT;o++){for(int j=0;j<8;j++)f[j]=(float)t.of[o][j];memcpy(T+T_OF+o*8,f,32);}memcpy(T+T_AQP,t.aqp,sizeof t.aqp);
  if(!k.t.coh){VkMappedMemoryRange r{VK_STRUCTURE_TYPE_MAPPED_MEMORY_RANGE,0,k.t.m,0,VK_WHOLE_SIZE};CK(vkFlushMappedMemoryRanges(dev,1,&r));}
  CK(vkResetFences(dev,1,&k.f));VkSubmitInfo si{VK_STRUCTURE_TYPE_SUBMIT_INFO};si.commandBufferCount=1;si.pCommandBuffers=&k.cb;CK(vkQueueSubmit(q,1,&si,k.f));return true;}
 bool fetch(int i,uint8_t*o){Slot&k=s[i];CK(vkWaitForFences(dev,1,&k.f,1,20000000000ull));if(!k.o.coh){VkMappedMemoryRange r{VK_STRUCTURE_TYPE_MAPPED_MEMORY_RANGE,0,k.o.m,0,VK_WHOLE_SIZE};CK(vkInvalidateMappedMemoryRanges(dev,1,&r));}memcpy(o,k.o.p,OUT_WORDS*4);return true;}
};
static const size_t NB=128*384*128;
static void orgOf(int i,int64_t&x,int64_t&z){static const int64_t F[3][2]={{3200,-4800},{-20480,9600},{0,0}};if(i<3){x=F[i][0];z=F[i][1];}else{uint32_t h=i*2654435761u;x=((int64_t)(h>>16)-32768)*128/8;z=((int64_t)((h*40503u)>>16)-32768)*128/8;x-=((x%128)+128)%128;z-=((z%128)+128)%128;}}
static std::string esc(std::string s){std::string r;for(char c:s){if(c=='"'||c=='\\')r+='\\';if((unsigned char)c>=32)r+=c;}return r;}
static int benchCpu(int th,double sec){
 std::atomic<int> next{3},done{0},alive{th};std::atomic<bool> stop{false};double t0=now(),c0=cpuSec();std::vector<std::thread> v;std::atomic<int> core[64]{};
 for(int i=0;i<th;i++)v.emplace_back([&]{Kern*k=new Kern;std::vector<uint8_t> o(NB);while(!stop){int64_t x,z;orgOf(next++,x,z);k->run(x,z,o.data());done++;int u=sched_getcpu();if(u>=0&&u<64)core[u]++;if(now()-t0>sec)stop=true;}delete k;alive--;});
 double seg=t0,first=0,last=0;int sn=0;double step=sec>=30?10:5;
 while(alive>0){usleep(20000);double t=now();if(t-seg>=step&&!stop){int d=done;double r=(d-sn)*64/(t-seg);if(first==0)first=r;last=r;fprintf(out,"{\"r\":\"seg\",\"t\":%.1f,\"cps\":%.2f}\n",t-t0,r);fflush(out);seg=t;sn=d;}}
 for(auto&t:v)t.join();double w=now()-t0,c=cpuSec()-c0;int n=done*64;if(first==0)first=last=n/w;
 fprintf(out,"{\"r\":\"cpu\",\"threads\":%d,\"chunks\":%d,\"wall\":%.3f,\"cpu\":%.3f,\"cps\":%.2f,\"cpu_ms\":%.3f,\"first\":%.2f,\"last\":%.2f,\"cores\":\"",th,n,w,c,n/w,c*1000/n,first,last);for(int i=0;i<64;i++)if(core[i])fprintf(out,"%d:%d ",i,(int)core[i]);fprintf(out,"\"}\n");fflush(out);return 0;}
static int fail(const std::string&e){fprintf(out,"{\"r\":\"gpu_error\",\"msg\":\"%s\"}\n",esc(e).c_str());fflush(out);return 3;}
static int gpuMain(double sec,bool cmp){
 Gpu*g=new Gpu;if(!g->init())return fail(g->err);
 fprintf(out,"{\"r\":\"gpu_info\",\"name\":\"%s\",\"api\":\"%u.%u.%u\",\"driver\":%u,\"f64\":%d,\"compile\":%.2f}\n",esc(g->pr.deviceName).c_str(),VK_VERSION_MAJOR(g->pr.apiVersion),VK_VERSION_MINOR(g->pr.apiVersion),VK_VERSION_PATCH(g->pr.apiVersion),g->pr.driverVersion,(int)g->ft.shaderFloat64,g->compile);fflush(out);
 std::vector<uint8_t> o(NB);int64_t x,z;
 if(cmp){size_t tot=0,df=0,sd=0;Kern*k=new Kern;std::vector<uint8_t> c(NB);for(int i=0;i<3;i++){orgOf(i,x,z);if(!g->submit(0,x,z)||!g->fetch(0,o.data()))return fail(g->err);k->run(x,z,c.data());for(size_t j=0;j<NB;j++){tot++;if(o[j]!=c[j]){df++;if((o[j]==1||o[j]==4)!=(c[j]==1||c[j]==4))sd++;}}}delete k;
  fprintf(out,"{\"r\":\"cmp\",\"blocks\":%zu,\"diff\":%zu,\"solid_diff\":%zu}\n",tot,df,sd);fflush(out);}
 if(sec<=0)return 0;
 orgOf(3,x,z);if(!g->submit(0,x,z)||!g->fetch(0,o.data()))return fail(g->err);
 int sub=4,done=0;double t0=now(),c0=cpuSec();orgOf(sub++,x,z);if(!g->submit(0,x,z))return fail(g->err);orgOf(sub++,x,z);if(!g->submit(1,x,z))return fail(g->err);
 int i=0;double seg=t0;int sn=0;double first=0,last=0;
 for(;;){if(!g->fetch(i,o.data()))return fail(g->err);done++;sn++;double t=now();
  if(t-seg>=(sec>=30?10:5)){double r=sn*64/(t-seg);if(first==0)first=r;last=r;fprintf(out,"{\"r\":\"seg\",\"t\":%.1f,\"cps\":%.2f}\n",t-t0,r);fflush(out);seg=t;sn=0;}
  if(t-t0>sec)break;orgOf(sub++,x,z);if(!g->submit(i,x,z))return fail(g->err);i^=1;}
 double w=now()-t0,c=cpuSec()-c0;int n=done*64;if(first==0)first=last=n/w;
 fprintf(out,"{\"r\":\"gpu\",\"chunks\":%d,\"wall\":%.3f,\"cpu\":%.3f,\"cps\":%.2f,\"cpu_ms\":%.3f,\"first\":%.2f,\"last\":%.2f}\n",n,w,c,n/w,c*1000/n,first,last);fflush(out);
 g->fetch(i^1,o.data());return 0;}
static int memTest(){
 const size_t n=256u<<20;char*a=(char*)malloc(n),*b=(char*)malloc(n);if(!a||!b)return 1;memset(a,1,n);memset(b,2,n);
 double t=now();int k=0;while(now()-t<3){memcpy(k&1?a:b,k&1?b:a,n);k++;}double bw=k*(double)n/(now()-t)/1e9;
 // バラバラな場所を順に読む速さ（1回あたりの待ち時間）
 size_t m=n/64;uint32_t*q=(uint32_t*)a;for(size_t i=0;i<m;i++)q[i*16]=(uint32_t)i;uint64_t s=88172645463325252ull;for(size_t i=m-1;i>0;i--){s^=s<<13;s^=s>>7;s^=s<<17;size_t j=s%i;std::swap(q[i*16],q[j*16]);}
 uint32_t p=0;const int c=10000000;t=now();for(int i=0;i<c;i++)p=q[(size_t)p*16];double ns=(now()-t)*1e9/c;
 fprintf(out,"{\"r\":\"mem\",\"gbs\":%.2f,\"ns\":%.1f,\"x\":%u}\n",bw,ns,p&1);fflush(out);return 0;}
static int ioTest(const char*path){
 const size_t bs=1<<20;const int n=256;std::vector<char> b(bs);uint64_t s=1;for(auto&c:b){s=s*6364136223846793005ull+1;c=(char)(s>>56);}
 int f=open(path,O_CREAT|O_TRUNC|O_RDWR,0600);if(f<0){fprintf(out,"{\"r\":\"io_error\",\"msg\":\"open\"}\n");return 1;}
 double t=now();for(int i=0;i<n;i++)if(write(f,b.data(),bs)!=(ssize_t)bs){close(f);unlink(path);fprintf(out,"{\"r\":\"io_error\",\"msg\":\"write\"}\n");return 1;}fsync(f);double w=n*(double)bs/(now()-t)/1e6;
 posix_fadvise(f,0,0,POSIX_FADV_DONTNEED);t=now();for(int i=0;i<n;i++)if(pread(f,b.data(),bs,(off_t)i*bs)<0)break;double r=n*(double)bs/(now()-t)/1e6;
 // ワールド保存に近い、小さな書き込みごとの確定
 t=now();int k=0;while(now()-t<3){s=s*6364136223846793005ull+1;if(pwrite(f,b.data(),4096,(off_t)((s>>33)%(n*256))*4096)<0)break;fdatasync(f);k++;}double sy=k/(now()-t);
 close(f);unlink(path);fprintf(out,"{\"r\":\"io\",\"write\":%.0f,\"read\":%.0f,\"sync\":%.0f}\n",w,r,sy);fflush(out);return 0;}
static std::string allowed(){cpu_set_t c;CPU_ZERO(&c);sched_getaffinity(0,sizeof c,&c);std::string a;for(int i=0;i<64;i++)if(CPU_ISSET(i,&c))a+=std::to_string(i)+" ";return a;}
static std::string line(const char*p){char l[200]="";if(FILE*h=fopen(p,"r")){if(!fgets(l,200,h))l[0]=0;fclose(h);}l[strcspn(l,"\n")]=0;return l;}
// 使えるコアの指定を全コアに広げてから測る。OSが許した分だけ広がる
static long num(const char*f,int i){char p[96];snprintf(p,96,f,i);return atol(line(p).c_str());}
// 使えるコアを広げる。fast なら、一番遅い組のコアを除く（全部同じ性能なら全コア）
static int widen(bool fast=false){
 int n=std::min<int>(64,sysconf(_SC_NPROCESSORS_CONF));long v[64],lo=0,hi=0;
 for(const char*f:{"/sys/devices/system/cpu/cpu%d/cpu_capacity","/sys/devices/system/cpu/cpu%d/cpufreq/cpuinfo_max_freq"}){lo=hi=v[0]=num(f,0);for(int i=1;i<n;i++){v[i]=num(f,i);lo=std::min(lo,v[i]);hi=std::max(hi,v[i]);}if(lo>0)break;}
 cpu_set_t c;CPU_ZERO(&c);for(int i=0;i<n;i++)if(!fast||lo<=0||lo==hi||v[i]>lo)CPU_SET(i,&c);return sched_setaffinity(0,sizeof c,&c)?errno:0;}
static int wideTest(double sec){
 std::string b=allowed();int e=widen();
 fprintf(out,"{\"r\":\"wide\",\"before\":\"%s\",\"after\":\"%s\",\"errno\":%d,\"top\":\"%s\",\"fg\":\"%s\",\"bg\":\"%s\"}\n",b.c_str(),allowed().c_str(),e,esc(line("/dev/cpuset/top-app/cpus")).c_str(),esc(line("/dev/cpuset/foreground/cpus")).c_str(),esc(line("/dev/cpuset/background/cpus")).c_str());fflush(out);
 return benchCpu((int)sysconf(_SC_NPROCESSORS_CONF),sec);}
static int infoTest(){
 cpu_set_t c;CPU_ZERO(&c);sched_getaffinity(0,sizeof c,&c);std::string a,f;int n=sysconf(_SC_NPROCESSORS_CONF);
 for(int i=0;i<n&&i<64;i++){if(CPU_ISSET(i,&c))a+=std::to_string(i)+" ";char p[96];snprintf(p,96,"/sys/devices/system/cpu/cpu%d/cpufreq/cpuinfo_max_freq",i);if(FILE*h=fopen(p,"r")){long v=0;if(fscanf(h,"%ld",&v)==1)f+=std::to_string(v/1000)+" ";fclose(h);}}
 std::string g;if(FILE*h=fopen("/proc/self/cgroup","r")){char l[200];while(fgets(l,200,h))if(strstr(l,"cpu")){l[strcspn(l,"\n")]=0;g+=std::string(l)+" ";}fclose(h);}
 fprintf(out,"{\"r\":\"info\",\"cores\":%d,\"allowed\":\"%s\",\"mhz\":\"%s\",\"cgroup\":\"%s\",\"hz\":%ld}\n",n,a.c_str(),f.c_str(),esc(g).c_str(),sysconf(_SC_CLK_TCK));fflush(out);return 0;}
int run(int ac,char**av){std::string m=ac>1?av[1]:"";double a=ac>2?atof(av[2]):10;
 if(m=="cpu"){int t=ac>3?atoi(av[3]):1;return benchCpu(t>0?t:(int)std::thread::hardware_concurrency(),a);}
 if(m=="mem")return memTest(); if(m=="io"&&ac>2)return ioTest(av[2]); if(m=="info")return infoTest(); if(m=="wide")return wideTest(a);
 // 使えるコアを広げてから、渡されたコマンドに置き換わる
 if(m=="exec"&&ac>3){widen(!strcmp(av[2],"fast"));execv(av[3],av+3);perror("exec");return 127;}
 if(m=="mix"){int r=0;std::thread g([&]{r=gpuMain(a,false);});benchCpu((int)std::thread::hardware_concurrency(),a);g.join();return r;}
 if(m=="gpu")return gpuMain(a,ac>3);
 if(m=="dump"){Kern*k=new Kern;std::vector<uint8_t> o(NB);for(int i=0;i<3;i++){int64_t x,z;orgOf(i,x,z);double t=now();k->run(x,z,o.data());fprintf(stderr,"cpu region %d %.2f ms/chunk\n",i,(now()-t)*1000/64);std::string f=std::string(av[2])+std::to_string(i)+".bin";FILE*h=fopen(f.c_str(),"wb");fwrite(o.data(),1,NB,h);fclose(h);}return 0;}
 fprintf(stderr,"usage: cpu SEC THREADS | gpu SEC [cmp]\n");return 2;}
int main(int c,char**v){return run(c,v);}
