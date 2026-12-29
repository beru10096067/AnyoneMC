// 1.20.1 のオーバーワールドの地形計算。同じ式を CPU（倍精度）と GPU（Vulkan 1.0、単精度）で使う。
#pragma once
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <memory>
#include <string>
#include <vector>
#include <dlfcn.h>
#define VK_NO_PROTOTYPES
#include <vulkan/vulkan.h>
#include "gen_defs.h"
#include "layout.h"
#include "gen_tables.h"
#include "gen_spv.h"
static double now(){return std::chrono::duration<double>(std::chrono::steady_clock::now().time_since_epoch()).count();}
static uint64_t rl(uint64_t x,int k){return x<<k|x>>(64-k);}
// ---------------- 乱数と、ワールドの種ごとの表 ----------------
struct Rng{uint64_t lo,hi;Rng(uint64_t a,uint64_t b):lo(a),hi(b){if(!(lo|hi)){lo=0x9E3779B97F4A7C15ull;hi=0x6A09E667F3BCC909ull;}}
 uint64_t next(){uint64_t L=lo,H=hi,r=rl(L+H,17)+L;H^=L;lo=rl(L,49)^H^(H<<21);hi=rl(H,28);return r;}
 double nextDouble(){return (next()>>11)*1.1102230246251565E-16;} float nextFloat(){return (next()>>40)*5.9604645E-8f;}
 int below(uint32_t b){for(;;){uint64_t m=(uint64_t)(uint32_t)next()*b;uint32_t k=(uint32_t)m;if(k<b&&k<(0u-b)%b)continue;return (int)(m>>32);}}};
struct Root{uint64_t lo,hi;Rng at(const uint64_t*h)const{return Rng(h[0]^lo,h[1]^hi);}};
static Root forkOf(Rng&r){uint64_t a=r.next();return {a,r.next()};}
static int64_t posSeed(int64_t x,int64_t y,int64_t z){int64_t q=(int64_t)(int32_t)((uint32_t)(int32_t)x*3129871u)^(int64_t)((uint64_t)z*116129781ull)^y;uint64_t u=q;u=u*u*42317861ull+u*11ull;return (int64_t)u>>16;}
static unsigned char PERM8[NPERM][256];static double PO[NPERM][3];static Root AQ,ORE;
static uint64_t mix64(uint64_t z){z=(z^z>>30)*0xBF58476D1CE4E5B9ull;z=(z^z>>27)*0x94D049BB133111EBull;return z^z>>31;}
static void seedRoot(int64_t seed,uint64_t&lo,uint64_t&hi){uint64_t l=(uint64_t)seed^0x6A09E667F3BCC909ull;Rng r(mix64(l),mix64(l+0x9E3779B97F4A7C15ull));Root f=forkOf(r);lo=f.lo;hi=f.hi;}
// lo, hi はサーバーの RandomState が持つ、すべての乱数の元
static void setRoot(uint64_t lo,uint64_t hi){
 Root root{lo,hi};Rng terrain=root.at(H_TERRAIN);
 for(int i=0;i<NPERM;i++){const Recipe&c=REC[i];Rng own(1,1);Rng*r=&terrain;
  if(c.w>=0){uint64_t n[2]={c.n0,c.n1},o[2]={c.o0,c.o1};Rng q=root.at(n);Root f=forkOf(q);for(int k=0;k<c.w;k++)f=forkOf(q);own=f.at(o);r=&own;}
  for(double&v:PO[i])v=r->nextDouble()*256;for(int k=0;k<256;k++)PERM8[i][k]=k;for(int k=0;k<256;k++)std::swap(PERM8[i][k],PERM8[i][k+r->below(256-k)]);}
 Rng a=root.at(H_AQUIFER),o=root.at(H_ORE);AQ=forkOf(a);ORE=forkOf(o);}
static int64_t fl(int64_t a,int64_t b){int64_t q=a/b;return q*b>a?q-1:q;}
static int RULE=0; // 版ごとの計算の違い（kern_post.inc）
struct Tab{int oi[NOCT][4];double of[NOCT][8];int aqp[NAQ];};
static void makeTab(Tab&t,int64_t ox,int64_t oz){
 for(int i=0;i<NOCT;i++){const Oct&o=OCT[i];double org[4]={(double)ox,0,(double)oz,0};
  double s[3]={o.sx,o.sy,o.sz},d[3]={o.dx,o.dy,o.dz};int a[3]={o.ax,o.ay,o.az};t.oi[i][0]=o.p;
  for(int k=0;k<3;k++){double w=a[k]<0?0:org[a[k]]/d[k];double v=PO[o.p][k]+w*s[k];double f=floor(v);t.oi[i][1+k]=(int)(((int64_t)f)&255);t.of[i][4+k-0]=v-f;t.of[i][k]=s[k];}
  t.of[i][3]=o.amp;t.of[i][7]=o.k;}
 int64_t bx=ox/16,bz=oz/16;
 for(int l=0;l<AQN;l++)for(int n=0;n<AQN;n++)for(int m=0;m<AQH;m++){int64_t x=bx+l-1,y=m-7,z=bz+n-1;
  int64_t q=posSeed(x,y,z);
  Rng r((uint64_t)q^AQ.lo,AQ.hi);int a=r.below(10),b=r.below(9),c=r.below(10);t.aqp[(l*AQN+n)*AQH+m]=a|b<<4|c<<8;}}
#define real double
#define FEPS 1.0000000116860974e-07
// 8×8チャンク分の途中の値。複数のスレッドが同じものを分担して埋める
struct Grid{Tab tab;double col[NCOL][4];int psl[NCOL],aqs[NAQ*2],skip[64];std::vector<double> cor;explicit Grid(bool full=true):cor(full?NCOR*8:0){}};
struct Kern{
 std::shared_ptr<Grid> g;double edge[4];double NV[NUSE];bool bh=false;double bv=0;
 explicit Kern(bool full=true):g(new Grid(full)){} explicit Kern(std::shared_ptr<Grid> s):g(std::move(s)){}
 static double floor(double x){return __builtin_floor(x);}
 static double abs(double x){return __builtin_fabs(x);} static int abs(int x){return x<0?-x:x;}
 static double min(double a,double b){return a<b?a:b;} static int min(int a,int b){return a<b?a:b;}
 static double max(double a,double b){return a>b?a:b;}
 static double clamp(double x,double a,double b){return x<a?a:x>b?b:x;}
 static int PM(int p,int i){return PERM8[p][i&255];}
 void barrierReset(){bh=false;} double barrierNoise(int x,int y,int z){if(!bh){bv=noise(N_BARRIER,x,y,z,0,0);bh=true;}return bv;}
#define OI(o,k) g->tab.oi[o][k]
#define OF(o,k) g->tab.of[o][k]
#define AQP(c) g->tab.aqp[c]
#define PSL(c) g->psl[c]
#define AQS(c) g->aqs[c]
#define SKIP(c) g->skip[c]
#define COL(o,k) (o<NCOL?g->col[o]:edge)[k]
 static constexpr int NVT[NVN]={NVTAB};static constexpr int US[NUSE]={USTAB};static constexpr int UE[NUSE]={UETAB};
#include "gen_kern.inc"
 static double tri(const double*c,int ch,double u,double v,double w){const int a=GY*8,b=GX*GY*8;c+=ch;
  double p=c[0]+v*(c[8]-c[0]),q=c[b]+v*(c[b+8]-c[b]),r=c[a]+v*(c[a+8]-c[a]),s=c[a+b]+v*(c[a+b+8]-c[a+b]);double e=p+u*(q-p),f=r+u*(s-r);return e+w*(f-e);}
 // 計算は4段階。同じ段階の中は番号ごとに独立なので、分担できる
 static constexpr int STAGES=4;static int parts(int stage){return stage==0?CN:stage==1?GX:stage==2?AQN:32;}
 void part(int stage,int i,uint8_t*o){
  if(stage==0)for(int j=0;j<CN;j++){int c=i*CN+j;columnEval((i-CMARG)*4,(j-CMARG)*4,c);g->psl[c]=surfaceEval(c);}
  else if(stage==1)for(int j=0;j<GX;j++){int c=(i+CMARG)*CN+j+CMARG;double x=i*4,z=j*4;for(int k=0;k<GY;k++){double y=k*8-64;double*d=&g->cor[((i*GX+j)*GY+k)*8];
   d[0]=corner0(x,y,z,c);d[1]=corner1(x,y,z,c);d[2]=corner2(x,y,z,c);d[3]=corner3(x,y,z,c);d[4]=corner4(x,y,z,c);d[5]=corner5(x,y,z,c);d[6]=corner6(x,y,z,c);d[7]=corner7(x,y,z,c);}}
  else if(stage==2){if(i<8)for(int j=0;j<8;j++)SKIP(i*8+j)=skipAbove(i*8+j);for(int c=i*AQN*AQH;c<(i+1)*AQN*AQH;c++){int l=i-1,n=(c/AQH)%AQN-1,m=c%AQH-7,q=AQP(c);
   int x=l*16+(q&15),y=m*12+(q>>4&15),z=n*16+(q>>8&15),k=colAt(x,z);
   bool a=deepDark(k,y),b=a;if((x|z)&3&&deepNear(k,y)){columnEval(x,z,NCOL);b=deepDark(NCOL,y);}
   AQS(c)=aquiferStatus(x,y,z,a);AQS(NAQ+c)=a==b?AQS(c):aquiferStatus(x,y,z,b);}}
  else for(int j=0;j<32;j++)for(int yy=383;yy>=0;yy--){const double*c=&g->cor[((i*GX+j)*GY+(yy>>3))*8];int y=yy-64;double v=(yy&7)/8.0;
   for(int a=0;a<4;a++)for(int b=0;b<4;b++){double u=a/4.0,w=b/4.0;double d=squeezeD(tri(c,0,u,v,w));
    if(tri(c,1,u,v,w)>=0)d=min(d,tri(c,2,u,v,w)+1.5*max(abs(tri(c,3,u,v,w)),abs(tri(c,4,u,v,w))));
    int s=substance(i*4+a,y,j*4+b,d);
    if(s==1&&y<=50&&y>=-60&&veinEdge(y,tri(c,5,u,v,w))>=0.4&&max(abs(tri(c,6,u,v,w)),abs(tri(c,7,u,v,w)))<0.08)s=4;
    o[(yy*128+i*4+a)*128+j*4+b]=s;}}}
 void run(int64_t ox,int64_t oz,uint8_t*o){makeTab(g->tab,ox,oz);for(int s=0;s<STAGES;s++)for(int i=0;i<parts(s);i++)part(s,i,o);}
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
 bool submit(int i,int64_t ox,int64_t oz){static Tab t;makeTab(t,ox,oz);return submit(i,t);}
 bool submit(int i,const Tab&t){Slot&k=s[i];uint32_t*T=(uint32_t*)k.t.p;memcpy(T+T_OI,t.oi,sizeof t.oi);float f[8];for(int o=0;o<NOCT;o++){for(int j=0;j<8;j++)f[j]=(float)t.of[o][j];memcpy(T+T_OF+o*8,f,32);}memcpy(T+T_AQP,t.aqp,sizeof t.aqp);T[T_RULE]=RULE;
  if(!k.t.coh){VkMappedMemoryRange r{VK_STRUCTURE_TYPE_MAPPED_MEMORY_RANGE,0,k.t.m,0,VK_WHOLE_SIZE};CK(vkFlushMappedMemoryRanges(dev,1,&r));}
  CK(vkResetFences(dev,1,&k.f));VkSubmitInfo si{VK_STRUCTURE_TYPE_SUBMIT_INFO};si.commandBufferCount=1;si.pCommandBuffers=&k.cb;CK(vkQueueSubmit(q,1,&si,k.f));return true;}
 bool fetch(int i,uint8_t*o){const uint8_t*p;if(!wait(i,p))return false;memcpy(o,p,OUT_WORDS*4);return true;}
 // 結果の並びは [y*128*128 + x*128 + z]。次に submit するまで読める
 bool wait(int i,const uint8_t*&p){Slot&k=s[i];CK(vkWaitForFences(dev,1,&k.f,1,5000000000ull));if(!k.o.coh){VkMappedMemoryRange r{VK_STRUCTURE_TYPE_MAPPED_MEMORY_RANGE,0,k.o.m,0,VK_WHOLE_SIZE};CK(vkInvalidateMappedMemoryRanges(dev,1,&r));}p=(const uint8_t*)k.o.p;return true;}
};
