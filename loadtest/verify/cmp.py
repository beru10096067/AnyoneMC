import sys,numpy as np
for i in range(3):
  a=np.fromfile(sys.argv[1]%i,dtype=np.uint8);b=np.fromfile(sys.argv[2]%i,dtype=np.uint8);d=a!=b
  print(i,'classes',np.bincount(a,minlength=5),'diff',d.sum(),'of',a.size)
  if d.any():
    m=np.zeros((5,5),int);np.add.at(m,(a[d],b[d]),1);print(m)
