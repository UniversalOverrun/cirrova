import sys, os
from PIL import Image, ImageDraw, ImageFont
S=768
im=Image.new("RGBA",(S,S),(0,0,0,0))
d=ImageDraw.Draw(im)
# fond rond bleu
d.ellipse((16,16,S-16,S-16), fill=(0,80,215,255))
# nuage blanc
w=(255,255,255,255)
d.ellipse((150,330,370,550), fill=w)
d.ellipse((260,210,520,470), fill=w)
d.ellipse((420,320,630,530), fill=w)
d.rounded_rectangle((150,420,630,550), radius=65, fill=w)
out=sys.argv[1]
for nom,t in [("mdpi",48),("hdpi",72),("xhdpi",96),("xxhdpi",144),("xxxhdpi",192)]:
    p=os.path.join(out,"mipmap-"+nom); os.makedirs(p,exist_ok=True)
    im.resize((t,t),Image.LANCZOS).save(os.path.join(p,"ic_launcher.png"))
im.resize((512,512),Image.LANCZOS).save(os.path.join(out,"..","icone-512.png"))
