import sys,cv2,numpy as np
o=sys.argv[1]; f=sys.argv[2:]; a=[cv2.resize(cv2.imread('/tmp/msx/shots/'+x+'.png'),(960,540),interpolation=cv2.INTER_AREA) for x in f]
if len(a)%2: a.append(np.zeros_like(a[0]))
cv2.imwrite('/tmp/msx/shots/'+o,np.vstack([np.hstack(a[i:i+2]) for i in range(0,len(a),2)]),[1,88])
