import java.io.*;import java.lang.reflect.*;
public class H{ static dhe.c BM()throws Exception{return (dhe.c)Class.forName("dhe$b").getField("a").get(null);} public static void main(String[] a)throws Exception{
 aa.a();acs.a();
 hg.b pr=me.a();
 dhy rs=dhy.a(pr.a(),dhp.c,42L);
 Object reg=jc.class.getField("aw").get(null);
 dhp st=(dhp)((he)pr.b((acp)reg).b((acp)dhp.c)).a();
 Method fp=dhn.class.getDeclaredMethod("a",dhp.class);fp.setAccessible(true);
 dgw.a pick=(dgw.a)fp.invoke(null,st);
 Constructor<?> k=null;for(Constructor<?> c:dho.class.getDeclaredConstructors())if(c.getParameterCount()==9)k=c;k.setAccessible(true);
 Method gs=dho.class.getDeclaredMethod("e");gs.setAccessible(true);
 int n=8;byte[] out=new byte[128*384*128];int[][] org={{3200,-4800},{-20480,9600},{0,0}};
 Object air=cpo.a.n(),water=cpo.G.n(),lava=cpo.H.n();
 for(int rep=0;rep<Integer.parseInt(a[0]);rep++)for(int q=0;q<org.length;q++){long t0=System.nanoTime();
  for(int cx=0;cx<n;cx++)for(int cz=0;cz<n;cz++){int X=org[q][0]+cx*16,Z=org[q][1]+cz*16;
   dho c=(dho)k.newInstance(4,rs,X,Z,st.f(),BM(),st,pick,dim.a());
   c.f();
   for(int i=0;i<4;i++){c.b(i);for(int j=0;j<4;j++)for(int y=47;y>=0;y--){c.b(y,j);for(int yy=7;yy>=0;yy--){int Y=(y-8)*8+yy;c.a(Y,yy/8.0);
     for(int xx=0;xx<4;xx++){int bx=X+i*4+xx;c.b(bx,xx/4.0);for(int zz=0;zz<4;zz++){int bz=Z+j*4+zz;c.c(bz,zz/4.0);
      Object s=c.e();byte v=(byte)(s==null?1:s==air?0:s==water?2:s==lava?3:4);
      out[((Y+64)*128+bx-org[q][0])*128+bz-org[q][1]]=v;}}}}c.h();}
   c.g();}
  double ms=(System.nanoTime()-t0)/1e6/64;System.out.printf("java region %d: %.2f ms/chunk%n",q,ms);
  try(FileOutputStream f=new FileOutputStream("r"+q+".bin")){f.write(out);}
 }}}
