import cairocffi as cairo, math, sys, os
BLUE=(0x0E/255,0xA5/255,0xE9/255); WHITE=(1,1,1); DARK=(0x03/255,0x69/255,0xA1/255)
def design(c, text=True):
    # 130x130 design coords (B3)
    c.set_line_cap(cairo.LINE_CAP_ROUND); c.set_line_join(cairo.LINE_JOIN_ROUND)
    c.save(); c.translate(-6,-12)
    c.set_source_rgb(*WHITE)
    c.set_line_width(6); c.move_to(48,32); c.curve_to(48+2/3*50,32+2/3*33, 48+2/3*50,98-2/3*33, 48,98); c.stroke()
    c.set_line_width(2); c.move_to(48,32); c.line_to(48,98); c.stroke()
    c.set_line_width(4); c.move_to(32,65); c.line_to(98,65); c.stroke()
    c.move_to(96,57); c.line_to(110,65); c.line_to(96,73); c.close_path(); c.fill()
    c.set_line_width(3)
    for dy in (-7,7): c.move_to(32,65); c.line_to(25,65+dy); c.stroke()
    c.restore()
    c.set_source_rgb(*WHITE); c.arc(104,28,15,0,2*math.pi); c.fill()
    c.set_source_rgb(*DARK); c.set_line_width(3)
    for i in range(8):
        a=i*math.pi/4; c.move_to(104+math.cos(a)*7.5,28+math.sin(a)*7.5); c.line_to(104+math.cos(a)*11,28+math.sin(a)*11); c.stroke()
    c.arc(104,28,5,0,2*math.pi); c.stroke()
    if text:
        c.set_source_rgb(*WHITE)
        c.select_font_face("Noto Sans CJK KR", cairo.FONT_SLANT_NORMAL, cairo.FONT_WEIGHT_BOLD)
        c.set_font_size(19); t="ATS 관리"
        xb,yb,w,h,xa,ya=c.text_extents(t); c.move_to(65-w/2-xb,117); c.show_text(t)

def legacy(size, path):
    s=cairo.ImageSurface(cairo.FORMAT_ARGB32,size,size); c=cairo.Context(s)
    k=size/130; c.scale(k,k)
    r=28
    c.new_path(); c.arc(130-r,r,r,-math.pi/2,0); c.arc(130-r,130-r,r,0,math.pi/2); c.arc(r,130-r,r,math.pi/2,math.pi); c.arc(r,r,r,math.pi,1.5*math.pi); c.close_path()
    c.set_source_rgb(*BLUE); c.fill()
    design(c); s.write_to_png(path)

def fg(size, path, content_dp=64):
    s=cairo.ImageSurface(cairo.FORMAT_ARGB32,size,size); c=cairo.Context(s)
    u=size/108; k=content_dp*u/130; off=(108-content_dp)/2*u
    c.translate(off,off); c.scale(k,k); design(c); s.write_to_png(path)

res=sys.argv[1]
for d,(L,F) in {"mdpi":(48,108),"hdpi":(72,162),"xhdpi":(96,216),"xxhdpi":(144,324),"xxxhdpi":(192,432)}.items():
    legacy(L,f"{res}/mipmap-{d}/ic_launcher.png"); fg(F,f"{res}/mipmap-{d}/ic_launcher_fg.png")
legacy(512,"/home/claude/iconwork/preview_512.png")
# adaptive preview: bg + fg with circle mask
s=cairo.ImageSurface(cairo.FORMAT_ARGB32,432,432); c=cairo.Context(s)
c.arc(216,216,144,0,2*math.pi); c.clip(); c.set_source_rgb(*BLUE); c.paint()
c.set_source_surface(cairo.ImageSurface.create_from_png(f"{res}/mipmap-xxxhdpi/ic_launcher_fg.png"),0,0); c.paint()
s.write_to_png("/home/claude/iconwork/preview_round.png")
