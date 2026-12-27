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
#include "terrain.h"
static double cpuSec(){rusage r;getrusage(RUSAGE_SELF,&r);return r.ru_utime.tv_sec+r.ru_stime.tv_sec+(r.ru_utime.tv_usec+r.ru_stime.tv_usec)*1e-6;}
static FILE*out=stdout;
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
int run(int ac,char**av){uint64_t lo,hi;seedRoot(42,lo,hi);setRoot(lo,hi);std::string m=ac>1?av[1]:"";double a=ac>2?atof(av[2]):10;
 if(m=="cpu"){int t=ac>3?atoi(av[3]):1;return benchCpu(t>0?t:(int)std::thread::hardware_concurrency(),a);}
 if(m=="mem")return memTest(); if(m=="io"&&ac>2)return ioTest(av[2]); if(m=="info")return infoTest(); if(m=="wide")return wideTest(a);
 // 使えるコアを広げてから、渡されたコマンドに置き換わる
 if(m=="exec"&&ac>3){widen(!strcmp(av[2],"fast"));execv(av[3],av+3);perror("exec");return 127;}
 if(m=="mix"){int r=0;std::thread g([&]{r=gpuMain(a,false);});benchCpu((int)std::thread::hardware_concurrency(),a);g.join();return r;}
 if(m=="gpu")return gpuMain(a,ac>3);
 if(m=="dump"){Kern*k=new Kern;std::vector<uint8_t> o(NB);for(int i=0;i<3;i++){int64_t x,z;orgOf(i,x,z);double t=now();k->run(x,z,o.data());fprintf(stderr,"cpu region %d %.2f ms/chunk\n",i,(now()-t)*1000/64);std::string f=std::string(av[2])+std::to_string(i)+".bin";FILE*h=fopen(f.c_str(),"wb");fwrite(o.data(),1,NB,h);fclose(h);}return 0;}
 fprintf(stderr,"usage: cpu SEC THREADS | gpu SEC [cmp]\n");return 2;}
int main(int c,char**v){return run(c,v);}
