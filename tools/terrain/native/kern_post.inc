int fdiv(int a,int b){return a>=0?a/b:-((b-1-a)/b);}
int colAt(int x,int z){return (fdiv(x,4)+CMARG)*CN+fdiv(z,4)+CMARG;}
int surfaceEval(int o){for(int y=320;y>=-64;y-=8)if(initialDensity(o,real(y))>0.390625)return y;return NOSURF;}
int globalLevel(int y){return y<-54?-54:63;}
int globalType(int y){return y<-54?3:2;}
int sOffX(int i){return i==0?0:(i<5?i-3:(i<8?i-8:(i==8?1:i-11)));}
int sOffZ(int i){return i==0?0:(i<5?-1:(i<9?0:1));}
real depthAt(int o,int y){return ygrad(real(y),-64.0,320.0,1.5,-1.5)+COL(o,0);}
// RULE: 4=1.21.2以降（まわりと水位が違う液体だけを、あとで流れを計算する対象にする） 8=1.21.9以降（地面より十分高い所の液体は対象にしない）
bool deepDark(int o,int y){return COL(o,3)<-0.225&&depthAt(o,y)>0.9;}
// 4ブロック単位の値と1ブロック単位の値で、deepDark が変わり得るか
bool deepNear(int o,int y){real e=COL(o,3)+0.225,d=depthAt(o,y)-0.9;return e<0.05&&d>-0.15&&(e>-0.05||d<0.15);}
// returns level*4+type
int aquiferStatus(int x,int y,int z,bool deep){
 int gl=globalLevel(y),gt=globalType(y);int lo=NOSURF;bool under=false;
 for(int i=0;i<13;i++){
  int s=PSL(colAt(x+16*sOffX(i),z+16*sOffZ(i)));int k=s==NOSURF?-2000000:s+8;bool c=i==0;
  if(c&&y-12>k)return gl*4+gt;
  bool f=y+12>k;
  if(f||c){int l=globalLevel(k);if(k<l){if(c)under=true;if(f)return l*4+globalType(k);}}
  lo=min(lo,s);}
 real a,b;
 if(deep){a=-1.0;b=-1.0;}
 else{real t=under?ygrad(real(lo+8-y),0.0,64.0,1.0,0.0):0.0;
  real n=clamp(noise(N_FLOOD,real(x),real(y),real(z),0.0,0.0),-1.0,1.0);
  b=n-(0.8-1.1*t);a=n-(0.4-1.2*t);}
 int lev;
 if(b>0.0)lev=gl;
 else if(a>0.0){int gy=fdiv(y,40);real n=noise(N_SPREAD,real(fdiv(x,16)),real(gy),real(fdiv(z,16)),0.0,0.0)*10.0;
  lev=min(lo,gy*40+20+int(floor(n/3.0))*3);}
 else return NOLEV*4+gt;
 int ty=gt;
 if(lev<=-10&&gt!=3){if(abs(noise(N_LAVA,real(fdiv(x,64)),real(fdiv(y,40)),real(fdiv(z,64)),0.0,0.0))>0.3)ty=3;}
 return lev*4+ty;}
int fluidAt(int st,int y){return y<(st>>2)?(st&3):0;}
real pressure(int x,int y,int z,int A,int B){
 int a=fluidAt(A,y),b=fluidAt(B,y);
 if((a==3&&b==2)||(a==2&&b==3))return 2.0;
 int la=A>>2,lb=B>>2;int j=abs(la-lb);if(j==0)return 0.0;
 real m=0.5*real(la+lb),d1=real(y)+0.5-m,d9=real(j)/2.0-abs(d1),r;
 if(d1>0.0)r=d9>0.0?d9/1.5:d9/2.5;else{real e=3.0+d9;r=e>0.0?e/3.0:e/10.0;}
 real n=0.0;if(r>=-2.0&&r<=2.0)n=barrierNoise(x,y,z);
 return 2.0*(n+r);}
// 公式は、計算中のチャンクの左上から19ブロックまでを4ブロック単位、その外を1ブロック単位の値で調べる。どちらの結果を使うか
int cellAt(int c,int x,int z){
 int q=AQP(c),i=c/(AQN*AQH)-1-fdiv(x,16),k=(c/AQH)%AQN-1-fdiv(z,16);
 return (i==0||(i==1&&(q&15)<4))&&(k==0||(k==1&&((q>>8)&15)<4))?c:c+NAQ;}
// チャンクごとの、これより上は地上の水位だけで決まる高さ。c = x*8+z
int skipAbove(int c){int m=-64;if((RULE&8)==0)return 1000;
 for(int i=-4;i<7;i++)for(int k=-4;k<7;k++){int s=PSL(colAt((c/8)*16+i*4,(c%8)*16+k*4));if(s!=NOSURF)m=max(m,s);}
 return (fdiv(m+20,12)+1)*12+10;}
// 0 air, 1 solid, 2 water, 3 lava, +8 = 後で流れを更新する液体
int substance(int x,int y,int z,real d){
 if(d>0.0)return 1;
 if(y<-54)return 3;
 if((RULE&8)!=0&&y>SKIP((x>>4)*8+(z>>4)))return fluidAt(globalLevel(y)*4+globalType(y),y);
 int l=fdiv(x-5,16),m=fdiv(y+1,12),n=fdiv(z-5,16);
 int d1=1<<30,d2=1<<30,d3=1<<30,d4=1<<30,c1=0,c2=0,c3=0,c4=0;
 for(int i=0;i<2;i++)for(int j=-1;j<2;j++)for(int k=0;k<2;k++){
  int c=((l+i+1)*AQN+(n+k+1))*AQH+(m+j+7);int q=AQP(c);
  int dx=(l+i)*16+(q&15)-x,dy=(m+j)*12+((q>>4)&15)-y,dz=(n+k)*16+((q>>8)&15)-z;int e=dx*dx+dy*dy+dz*dz;
  if(d1>=e){d4=d3;c4=c3;d3=d2;c3=c2;d2=d1;c2=c1;d1=e;c1=c;}else if(d2>=e){d4=d3;c4=c3;d3=d2;c3=c2;d2=e;c2=c;}else if(d3>=e){d4=d3;c4=c3;d3=e;c3=c;}else if(d4>=e){d4=e;c4=c;}}
 int A=AQS(cellAt(c1,x,z));real s12=1.0-real(d2-d1)/25.0;int f=fluidAt(A,y);
 // 近さの差は整数で比べる。GPUの割り算は、ちょうど0になる所で少しずれることがある
 if(d2-d1>=25)return f>0&&d2-d1<=44&&((RULE&4)==0||A!=AQS(cellAt(c2,x,z)))?f+8:f;
 if(f==2&&y-1<-54)return f+8;
 barrierReset();
 int B=AQS(cellAt(c2,x,z));if(d+s12*pressure(x,y,z,A,B)>0.0)return 1;
 int C=AQS(cellAt(c3,x,z));real s13=1.0-real(d3-d1)/25.0;if(d3-d1<25){if(d+s12*s13*pressure(x,y,z,A,C)>0.0)return 1;}
 real s23=1.0-real(d3-d2)/25.0;if(d3-d2<25){if(d+s12*s23*pressure(x,y,z,B,C)>0.0)return 1;}
 if(f>0&&(RULE&4)!=0&&A==B&&(d3-d2>44||B==C)&&(d3-d1>44||(A==C&&(d4-d1>44||A==AQS(cellAt(c4,x,z))))))return f;
 return f>0?f+8:f;}
real squeezeD(real v){real c=clamp(v*0.64,-1.0,1.0);return c/2.0-c*c*c/24.0;}
real veinEdge(int y,real tog){ // >=0.4 => candidate
 int hi=tog>0.0?50:-8,lo=tog>0.0?0:-60;int a=hi-y,b=y-lo;if(a<0||b<0)return -1.0;
 return abs(tog)+ygrad(real(min(a,b)),0.0,20.0,-0.2,0.0);}
