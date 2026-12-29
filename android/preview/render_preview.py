#!/usr/bin/env python3
"""Host preview render of Squirtle Link screens (PREVIEW, not device).
Mirrors MainActivity layout numbers/tokens so QA vs mocks is meaningful.
Regenerate: python3 render_preview.py
"""
import math, os
from PIL import Image, ImageDraw, ImageFont

S = 2  # render scale; design units = dp
BG=(5,7,10); CARD=(23,27,33); CARD2=(32,38,47); SUB=(154,163,174)
BLUE=(46,140,255); GREEN=(34,211,95); LINE=(42,49,59); WHITE=(255,255,255); BLACK=(5,7,10)
F="/usr/share/fonts/truetype/noto/NotoSans-%s.ttf"
def font(size, w="Regular"): return ImageFont.truetype(F%w, int(size*S))
BASE=os.path.dirname(os.path.abspath(__file__))
logo=Image.open(os.path.join(BASE,"..","assets","ps-logo.png")).convert("RGBA")

def canvas(w,h): 
    im=Image.new("RGB",(w*S,h*S),BG); return im, ImageDraw.Draw(im,"RGBA")
def rr(d,box,rad,fill=None,outline=None,width=1):
    d.rounded_rectangle([v*S for v in box],radius=rad*S,fill=fill,outline=outline,width=int(width*S))
def tx(d,s,x,y,size,color=WHITE,w="Regular",anchor="la"):
    d.text((x*S,y*S),s,font=font(size,w),fill=color,anchor=anchor)
def grad(im,box,c1,c2):
    x0,y0,x1,y1=[int(v*S) for v in box]
    for yy in range(y0,y1):
        t=(yy-y0)/max(1,y1-y0)
        c=tuple(int(c1[i]+(c2[i]-c1[i])*t) for i in range(3))
        ImageDraw.Draw(im).line([(x0,yy),(x1,yy)],fill=c)
def ridges(im,d,w,h,base_fracs):
    for i,bf in enumerate(base_fracs):
        pts=[(0,h)]
        for s in range(9):
            pts.append((w*s/8, h*bf+math.sin(s*1.4+i*2.0)*22))
        pts.append((w,h))
        d.polygon([(x*S,y*S) for x,y in pts],fill=(0,0,0,85+i*34))

def header(im,d,w):
    lh=30; lw=lh*logo.width/logo.height
    im.paste(logo.resize((int(lw*S),int(lh*S)),Image.LANCZOS),(int(22*S),int(18*S)),logo.resize((int(lw*S),int(lh*S)),Image.LANCZOS))
    x=22+lw+12
    tx(d,"Squirtle Link",x,25,19,WHITE,"Medium")
    tx(d,"Jailbreak streaming",x,44,12.5,SUB)
    gx,gy=w-40,34
    d.ellipse([(gx-7)*S,(gy-7)*S,(gx+7)*S,(gy+7)*S],outline=WHITE,width=int(2*S))
    for i in range(8):
        a=i*math.pi/4
        d.line([((gx+math.cos(a)*9)*S,(gy+math.sin(a)*9)*S),((gx+math.cos(a)*12)*S,(gy+math.sin(a)*12)*S)],fill=WHITE,width=int(2*S))

def title(d,t,sub):
    tx(d,t,22,86,40,WHITE,"Light"); tx(d,sub,22,136,15,SUB)

def gamepad(d,cx,cy,color):
    pts=[(-13,8),(-15,0),(-12,-8),(-6,-10),(-3,-7),(3,-7),(6,-10),(12,-8),(15,0),(13,8),(9,12),(5,10),(3,6),(-3,6),(-5,10),(-9,12),(-13,8)]
    d.line([((cx+px)*S,(cy+py)*S) for px,py in pts],fill=color,width=int(2.2*S),joint="curve")
    d.ellipse([(cx-7.8)*S,(cy-2.8)*S,(cx-4.2)*S,(cy+0.8)*S],fill=color)
    d.ellipse([(cx+4.2)*S,(cy-2.8)*S,(cx+7.8)*S,(cy+0.8)*S],fill=color)
def magnifier(d,cx,cy,color):
    d.ellipse([(cx-11)*S,(cy-11)*S,(cx+5)*S,(cy+5)*S],outline=color,width=int(2.4*S))
    d.line([((cx+3)*S,(cy+3)*S),((cx+11)*S,(cy+11)*S)],fill=color,width=int(2.4*S))
def gear(d,cx,cy,color):
    d.ellipse([(cx-6)*S,(cy-6)*S,(cx+6)*S,(cy+6)*S],outline=color,width=int(2*S))
    for i in range(8):
        a=i*math.pi/4
        d.line([((cx+math.cos(a)*8)*S,(cy+math.sin(a)*8)*S),((cx+math.cos(a)*11)*S,(cy+math.sin(a)*11)*S)],fill=color,width=int(2*S))
def chevron(d,cx,cy):
    d.line([((cx-4)*S,(cy-7)*S),((cx+4)*S,cy*S),((cx-4)*S,(cy+7)*S)],fill=SUB,width=int(2.2*S))

def tabbar(im,d,w,h,sel):
    y=h-78
    d.rectangle([0,y*S,w*S,h*S],fill=(10,13,17))
    d.rectangle([0,y*S,w*S,(y+1)*S],fill=LINE)
    for i,label in enumerate(["Connect","Join","Settings"]):
        cx=w/3*i+w/6; col=WHITE if sel==i else SUB
        if sel==i: rr(d,(cx-52,y+8,cx+52,y+62),18,fill=CARD2)
        [gamepad,magnifier,gear][i](d,cx,y+28,col)
        tx(d,label,cx,y+46,12,col,"Medium" if sel==i else "Regular","ma")

def toggle(d,x,y,on):
    rr(d,(x,y,x+54,y+32),16,fill=GREEN if on else (58,66,77))
    cx=x+37 if on else x+17
    d.ellipse([(cx-13)*S,(y+3)*S,(cx+13)*S,(y+29)*S],fill=WHITE)
    if on:
        d.line([((cx-5.5)*S,(y+16)*S),((cx-1.5)*S,(y+20)*S),((cx+6)*S,(y+11.5)*S)],fill=(11,61,30),width=int(2.4*S))

# ---- Connect ----
def connect():
    W,H=390,844; im,d=canvas(W,H); header(im,d,W); title(d,"Connect","Your PS5, anywhere in the house.")
    x,w,y=22,W-44,168
    card=Image.new("RGB",(int(w*S),int(156*S)))
    grad(card,(0,0,w,156),(11,42,74),(18,59,46))
    cd=ImageDraw.Draw(card,"RGBA")
    for i in range(3):
        pts=[(0,156)]+[(w*s/6,58+i*30+math.sin(s*1.7+i*2.1)*16) for s in range(7)]+[(w,156)]
        cd.polygon([(px*S,py*S) for px,py in pts],fill=(0,0,0,102+i*34))
    lg=logo.resize((int(96*logo.width/logo.height*S),int(96*S)),Image.LANCZOS)
    lg.putalpha(lg.split()[3].point(lambda a:int(a*0.18)))
    card.paste(lg,(int((w-96*logo.width/logo.height-18)*S),int(14*S)),lg)
    cd.rectangle([0,92*S,w*S,156*S],fill=(0,0,0,179))
    mask=Image.new("L",card.size,0); ImageDraw.Draw(mask).rounded_rectangle([0,0,card.width,card.height],radius=22*S,fill=255)
    im.paste(card,(int(x*S),int(y*S)),mask)
    d.ellipse([(x+15.5)*S,(y+107.5)*S,(x+24.5)*S,(y+116.5)*S],fill=SUB)
    tx(d,"PS5 HOST",x+32,y+106,11.5,WHITE,"Medium")
    tx(d,"Living Room PS5",x+18,y+122,21,WHITE,"Medium")
    tx(d,"192.168.1.143",x+w-18,y+128,13,(214,220,228),"Regular","ra")
    y+=170
    rr(d,(x+14,y,x+w-14,y+54),27,fill=WHITE)
    tx(d,"Play My PS5",W/2,y+16,17,BLACK,"Medium","ma"); y+=68
    chips=[("1080p","60 fps"),("HEVC","HDR"),("50 Mbps","Local")]
    cw=(w-20)/3
    for i,(a,b) in enumerate(chips):
        cx=x+i*(cw+10); rr(d,(cx,y,cx+cw,y+56),16,fill=CARD)
        tx(d,a,cx+14,y+9,16,WHITE,"Medium"); tx(d,b,cx+14,y+32,12.5,SUB)
    y+=70
    rr(d,(x,y,x+w,y+76),20,fill=CARD); magnifier(d,x+34,y+38,WHITE)
    tx(d,"Join a Stream",x+64,y+16,18,WHITE,"Medium"); tx(d,"Enter a host code",x+64,y+44,13.5,SUB)
    chevron(d,x+w-26,y+38); y+=90
    rr(d,(x,y,x+w,y+104),20,fill=CARD); gamepad(d,x+34,y+34,WHITE)
    tx(d,"Hosting on PS5",x+64,y+21,18,WHITE,"Medium")
    tx(d,"Start hosting from the console",x+64,y+49,13.5,SUB)
    rr(d,(x+64,y+72,x+150,y+96),12,fill=(20,53,31))
    tx(d,"On console",x+107,y+77,12.5,GREEN,"Medium","ma"); y+=118
    tx(d,"Not checked yet",x+4,y,13,SUB); y+=26
    rr(d,(x,y,x+w,y+52),26,fill=CARD2)
    tx(d,"Preview touch controls",W/2,y+15,15.5,WHITE,"Medium","ma")
    tabbar(im,d,W,H,0); return im

# ---- Join ----
def join():
    W,H=390,844; im,d=canvas(W,H); header(im,d,W); title(d,"Join a Stream","Ask the host for their 8-digit code.")
    x,w,y=22,W-44,172; code="483920"
    bw=(w-56)/8
    for i in range(8):
        bx=x+i*(bw+8); rr(d,(bx,y,bx+bw,y+58),13,fill=CARD2)
        if i==len(code): rr(d,(bx,y,bx+bw,y+58),13,outline=BLUE,width=1.8)
        if i<len(code): tx(d,code[i],bx+bw/2,y+15,24,WHITE,"Medium","ma")
    y+=70; tx(d,"Host code",x,y,13,SUB); tx(d,"6 of 8",x+w,y,13,SUB,"Regular","ra"); y+=36
    rr(d,(x,y,x+w,y+196),22,fill=CARD)
    tx(d,"Ready to request",x+24,y+27,19,WHITE,"Medium")
    tx(d,"The host approves on their PS5.",x+24,y+57,14,SUB)
    tx(d,"You join directly — no phone middleman.",x+24,y+77,14,SUB)
    d.rectangle([(x+24)*S,(y+108)*S,(x+w-24)*S,(y+109)*S],fill=LINE)
    tx(d,"Requested permission",x+24,y+121,13.5,SUB)
    rr(d,(x+24,y+146,x+168,y+186),20,fill=WHITE)
    tx(d,"Control",x+96,y+156,15.5,BLACK,"Medium","ma")
    tx(d,"View only",x+182+(w-206)/2,y+156,15.5,SUB,"Medium","ma")
    y+=210
    rr(d,(x,y,x+w,y+76),20,fill=CARD)
    tx(d,"Voice chat",x+64,y+16,17,WHITE,"Medium"); tx(d,"Talk with the host",x+64,y+44,13.5,SUB)
    d.arc([(x+22)*S,(y+22)*S,(x+48)*S,(y+52)*S],180,360,fill=WHITE,width=int(2.2*S))
    rr(d,(x+20,y+36,x+27,y+50),3,fill=WHITE); rr(d,(x+43,y+36,x+50,y+50),3,fill=WHITE)
    toggle(d,x+w-76,y+22,True); y+=92
    rr(d,(x,y,x+w,y+54),27,fill=WHITE)
    tx(d,"Send request",W/2,y+16,16,BLACK,"Medium","ma")
    tabbar(im,d,W,H,1); return im

# ---- Settings ----
def section(d,x,w,y,name,rows):
    tx(d,name,x+4,y,12,SUB,"Medium"); y+=24
    total=sum(74 if r[0]=="slider" else 54 for r in rows)
    rr(d,(x,y,x+w,y+total),20,fill=CARD); ry=y
    for i,r in enumerate(rows):
        h=74 if r[0]=="slider" else 54
        tx(d,r[1],x+20,ry+17,16.5,WHITE)
        if r[0] in ("value","info"):
            tx(d,r[2],x+w-(42 if r[0]=="value" else 20),ry+18,15,SUB,"Regular","ra")
            if r[0]=="value": chevron(d,x+w-24,ry+28)
        elif r[0]=="toggle":
            if r[2]: tx(d,r[2],x+w-88,ry+18,15,SUB,"Regular","ra")
            toggle(d,x+w-74,ry+11,r[3])
        else:
            tx(d,r[2],x+w-20,ry+18,15,SUB,"Regular","ra")
            mn,mx,val=r[3],r[4],r[5]; frac=(val-mn)/(mx-mn)
            rr(d,(x+20,ry+52,x+w-20,ry+57),2.5,fill=(51,59,70))
            rr(d,(x+20,ry+52,x+20+(w-40)*frac,ry+57),2.5,fill=BLUE)
            cx=x+20+(w-40)*frac
            d.ellipse([(cx-11)*S,(ry+43.5)*S,(cx+11)*S,(ry+65.5)*S],fill=WHITE)
        ry+=h
        if i<len(rows)-1: d.rectangle([(x+20)*S,ry*S,(x+w-20)*S,(ry+1)*S],fill=LINE)
    return y+total+22

def settings():
    W,H=390,844; im,d=canvas(W,H); header(im,d,W); title(d,"Settings","Stream quality and controls.")
    x,w,y=22,W-44,172
    y=section(d,x,w,y,"VIDEO",[
        ("value","Resolution","1080p"),("value","Frame rate","60 fps"),
        ("value","Codec","HEVC"),("slider","Bitrate","50 Mbps",5,100,50),
        ("toggle","HDR",None,True),("toggle","Upscale (FSR)",None,True),
        ("slider","Sharpen (RCAS)","50%",0,100,50),
        ("toggle","Frame generation",None,False)])
    y=section(d,x,w,y,"CONTROLS",[
        ("info","Touch layout","DualSense"),
        ("slider","Button opacity","55%",20,100,55),
        ("toggle","Haptics",None,True)])
    # audio section starts below fold in app (scrollable); show top of it
    section(d,x,w,y,"AUDIO & NETWORK",[
        ("toggle","Game audio","Stereo",True),("toggle","Microphone",None,True),
        ("info","Network","— · — loss")])
    tabbar(im,d,W,H,2); return im

# ---- Gameplay ----
def gameplay():
    W,H=844,390; im,d=canvas(W,H)
    grad(im,(0,0,W,H),(10,30,51),(10,46,34)); d=ImageDraw.Draw(im,"RGBA")
    ridges(im,d,W,H,[0.45,0.63,0.81])
    op=0.55; fill=(8,10,14,int(255*op)); stroke=(255,255,255,int(255*min(1,op+0.38)))
    d.ellipse([(W*0.018-4)*S,(H*0.032-4)*S,(W*0.018+4)*S,(H*0.032+4)*S],fill=GREEN)
    label="Not connected — preview · tap PS to exit"
    lw=d.textlength(label,font=font(11))/S+28
    rr(d,(W/2-lw/2,H*0.755,W/2+lw/2,H*0.755+26),13,fill=(0,0,0,153))
    tx(d,label,W/2,H*0.755+7,11,WHITE,"Regular","ma")
    def pill(cx,cy,hw,hh,text,size=19):
        rr(d,(cx-hw,cy-hh,cx+hw,cy+hh),hh,fill=fill,outline=stroke,width=1.8)
        tx(d,text,cx,cy-size*0.36,size,WHITE,"Medium","ma")
    tw,th,ty=W*0.056,H*0.052,H*0.095
    pill(W*0.078,ty,tw,th,"L2"); pill(W*0.201,ty,tw,th,"L1")
    pill(W*0.799,ty,tw,th,"R1"); pill(W*0.922,ty,tw,th,"R2")
    # share / options
    for cx,name in [(W*0.365,"Share"),(W*0.635,"Options")]:
        cy=H*0.105; rr(d,(cx-15,cy-24,cx+15,cy+24),15,fill=fill,outline=stroke,width=1.8)
        if name=="Share":
            d.line([((cx)*S,(cy-11)*S),((cx-6)*S,(cy-4)*S)],fill=WHITE,width=int(2*S))
            d.line([((cx)*S,(cy-11)*S),((cx+6)*S,(cy-4)*S)],fill=WHITE,width=int(2*S))
            d.line([((cx)*S,(cy-11)*S),((cx)*S,(cy+5)*S)],fill=WHITE,width=int(2*S))
            d.line([((cx-8)*S,(cy+1)*S),((cx-8)*S,(cy+11)*S),((cx+8)*S,(cy+11)*S),((cx+8)*S,(cy+1)*S)],fill=WHITE,width=int(2*S))
        else:
            for i in (-1,0,1):
                d.line([((cx-7)*S,(cy+i*6)*S),((cx+7)*S,(cy+i*6)*S)],fill=WHITE,width=int(2*S))
        tx(d,name,cx,cy+30,12.5,WHITE,"Regular","ma")
    # touchpad
    cx,cy,hw,hh=W*0.5,H*0.105,W*0.087,H*0.062
    pts=[(cx-hw+14,cy-hh),(cx+hw-14,cy-hh),(cx+hw-6,cy+hh*0.8),(cx+hw-16,cy+hh),
         (cx-hw+16,cy+hh),(cx-hw+6,cy+hh*0.8)]
    d.polygon([(px*S,py*S) for px,py in pts],fill=fill,outline=stroke,width=int(1.8*S))
    tx(d,"TOUCH PAD",cx,cy-8,15,WHITE,"Regular","ma")
    # dpad petals
    dcx,dcy,off=W*0.105,H*0.66,50
    base=[(-0.62,-1),(0.62,-1),(1,-0.35),(0.55,0.55),(0,1),(-0.55,0.55),(-1,-0.35)]
    for name,dx,dy,rot in [("U",0,-off,0),("D",0,off,1),("L",-off,0,2),("R",off,0,3)]:
        px,py=dcx+dx,dcy+dy; hw2,hh2=(27,32) if name in "UD" else (32,27)
        pts=[]
        for bx,by in base:
            if rot==0: rx,ry=bx,by
            elif rot==1: rx,ry=-bx,-by
            elif rot==2: rx,ry=by,-bx
            else: rx,ry=-by,bx
            pts.append(((px+rx*hw2)*S,(py+ry*hh2)*S))
        d.polygon(pts,fill=fill,outline=stroke,width=int(1.8*S))
        s=9
        if name=="U": g=[(px,py-s),(px-s,py+s*0.7),(px+s,py+s*0.7)]
        elif name=="D": g=[(px,py+s),(px-s,py-s*0.7),(px+s,py-s*0.7)]
        elif name=="L": g=[(px-s,py),(px+s*0.7,py-s),(px+s*0.7,py+s)]
        else: g=[(px+s,py),(px-s*0.7,py-s),(px-s*0.7,py+s)]
        d.polygon([(gx*S,gy*S) for gx,gy in g],fill=WHITE)
    # sticks
    for cx2,lab in [(W*0.238,"L3"),(W*0.688,"R3")]:
        cy2=H*0.76
        d.ellipse([(cx2-54)*S,(cy2-54)*S,(cx2+54)*S,(cy2+54)*S],outline=stroke,width=int(1.8*S))
        d.ellipse([(cx2-35)*S,(cy2-35)*S,(cx2+35)*S,(cy2+35)*S],fill=fill,outline=stroke,width=int(1.8*S))
        d.ellipse([(cx2-29)*S,(cy2-29)*S,(cx2+29)*S,(cy2+29)*S],outline=(255,255,255,120),width=int(1.2*S))
        tx(d,lab,cx2,cy2+60,13,WHITE,"Regular","ma")
    # face buttons
    fcx,fcy,foff=W*0.888,H*0.60,54; s=15
    for name,dx,dy in [("T",0,-foff),("S",-foff,0),("C",foff,0),("X",0,foff)]:
        bx,by=fcx+dx,fcy+dy
        d.ellipse([(bx-39)*S,(by-39)*S,(bx+39)*S,(by+39)*S],fill=fill,outline=stroke,width=int(1.8*S))
        if name=="T":
            d.line([((bx)*S,(by-s)*S),((bx-s)*S,(by+s*0.78)*S),((bx+s)*S,(by+s*0.78)*S),((bx)*S,(by-s)*S)],fill=WHITE,width=int(3.2*S),joint="curve")
        elif name=="S":
            d.rectangle([(bx-s*0.85)*S,(by-s*0.85)*S,(bx+s*0.85)*S,(by+s*0.85)*S],outline=WHITE,width=int(3.2*S))
        elif name=="C":
            d.ellipse([(bx-s*0.9)*S,(by-s*0.9)*S,(bx+s*0.9)*S,(by+s*0.9)*S],outline=WHITE,width=int(3.2*S))
        else:
            d.line([((bx-s*0.8)*S,(by-s*0.8)*S),((bx+s*0.8)*S,(by+s*0.8)*S)],fill=WHITE,width=int(3.2*S))
            d.line([((bx+s*0.8)*S,(by-s*0.8)*S),((bx-s*0.8)*S,(by+s*0.8)*S)],fill=WHITE,width=int(3.2*S))
    # PS + mute
    hh=38; ww=hh*logo.width/logo.height
    lg=logo.resize((int(ww*S),int(hh*S)),Image.LANCZOS)
    im.paste(lg,(int((W/2-ww/2)*S),int((H*0.865-hh/2)*S)),lg)
    pill(W/2,H*0.945,34,14,"Mute",13.5)
    return im

screens=[("01 Connect",connect()),("02 Join a Stream",join()),
         ("05 Settings",settings()),("03/04 Gameplay controls (preview)",gameplay())]
for name,im in screens:
    im.save(os.path.join(BASE,name.split()[0].replace("/","-")+".png"))
# contact sheet
pad=36; label_h=44
pw=390; ph=844; gw=844; gh=390
sheet_w=pad+ (pw+pad)*3
sheet_h=pad+label_h+ph+pad+label_h+gh+pad
sheet=Image.new("RGB",(sheet_w*S//2,sheet_h*S//2),(16,18,22))
sd=ImageDraw.Draw(sheet)
def paste(im,x,y,w,h):
    sheet.paste(im.resize((w,h),Image.LANCZOS),(x,y))
for i,(name,im) in enumerate(screens[:3]):
    x=(pad+i*(pw+pad))//1; 
    sd.text((x,pad//2),name,font=ImageFont.truetype(F%"Medium",30),fill=WHITE)
    paste(im,x,pad+label_h-18,pw,ph)
sd.text((pad,pad+label_h+ph+pad//2),screens[3][0]+"   ·   PREVIEW — host render, not device",
        font=ImageFont.truetype(F%"Medium",30),fill=(255,210,90))
paste(screens[3][1],pad,pad+label_h+ph+pad+label_h-18,gw,gh)
out=os.path.expanduser("~/workspace/your_files/SquirtleLink-preview-v1.0.0.png")
sheet.save(out); print(out, sheet.size)
