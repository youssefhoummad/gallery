import subprocess,time,os,re,xml.etree.ElementTree as ET
PKG='com.temzit.gallery'
def adb(*a):return subprocess.check_output(['adb',*a],text=True).strip()
def shell(*a):return adb('shell',*a)
def ui():
 shell('uiautomator','dump','/sdcard/window.xml')
 return list(ET.fromstring(adb('exec-out','cat','/sdcard/window.xml')).iter('node'))
def center(n):
 x1,y1,x2,y2=map(int,re.findall(r'\d+',n.get('bounds')));return (x1+x2)//2,(y1+y2)//2
def tap(n):
 x,y=center(n);shell('input','tap',str(x),str(y));time.sleep(1.5)
def tap_text(label):
 ns=[n for n in ui() if n.get('text')==label];assert ns,'Missing '+label;tap(ns[0])
def tap_id(rid):
 ns=[n for n in ui() if n.get('resource-id')==PKG+':id/'+rid];assert ns,'Missing id '+rid;tap(ns[0])
def has_text(label):return any(n.get('text')==label for n in ui())
def has_id(rid):return any(n.get('resource-id')==PKG+':id/'+rid for n in ui())
def bounds(rid):
 ns=[n for n in ui() if n.get('resource-id')==PKG+':id/'+rid]
 if not ns:fail('missing view '+rid)
 return list(map(int,re.findall(r'\d+',ns[0].get('bounds'))))
def shot(name):
 os.makedirs('screenshots',exist_ok=True)
 with open('screenshots/'+name+'.png','wb') as f:subprocess.run(['adb','exec-out','screencap','-p'],stdout=f,check=True)
def fail(msg):
 os.makedirs('screenshots',exist_ok=True)
 open('screenshots/editor-logcat.txt','w').write(adb('logcat','-d','-s','AndroidRuntime:E','System.err:V'))
 shot('edit-failure');raise SystemExit('EDITOR CHECK FAILED: '+msg)
def launch():
 shell('input','keyevent','4');shell('input','keyevent','3')
 shell('am','start','-W','-n',PKG+'/.ui.main.MainActivity');time.sleep(3)

from PIL import Image as I, ImageStat
def mean_of(path,box):
    return ImageStat.Stat(I.open(path).convert('L').crop(box)).mean[0]
def sat_of(path,box):
    im=I.open(path).convert('RGB').crop(box).resize((60,60))
    px=list(im.getdata());return sum(max(p)-min(p) for p in px)/len(px)

# A coloured gradient, so saturation changes are measurable as well as brightness.
img=I.new('RGB',(900,1200)); px=img.load()
for y in range(1200):
    for x in range(900):
        f=x/899.0
        px[x,y]=(int(230-190*f), int(120-30*f), int(40+190*f))
img.save('/tmp/e.jpg',quality=92)

shell('wm','density','160');shell('wm','size','393x851');time.sleep(2)
adb('install','-r','app.apk')
shell('pm','clear',PKG)
shell('mkdir','-p','/sdcard/DCIM/Camera')
shell('rm','-f','/sdcard/DCIM/Camera/edited_*.jpg')
adb('push','/tmp/e.jpg','/sdcard/DCIM/Camera/EditTest.jpg')
shell('am','broadcast','-a','android.intent.action.MEDIA_SCANNER_SCAN_FILE','-d','file:///sdcard/DCIM/Camera/EditTest.jpg')
time.sleep(2)
shell('cmd','locale','set-app-locales',PKG,'--user','0','--locales','ar')
launch()
if has_text('تخطي'):tap_text('تخطي')
shell('pm','grant',PKG,'android.permission.READ_MEDIA_IMAGES')
shell('pm','grant',PKG,'android.permission.READ_MEDIA_VIDEO')
time.sleep(2);shell('am','force-stop',PKG);launch();time.sleep(2)

ns=[n for n in ui() if n.get('resource-id')==PKG+':id/thumb']
if not ns:fail('no photo tile to open')
tap(ns[0]);time.sleep(2.5)
tap_id('btn_more');time.sleep(1)
tap_text('تحرير');time.sleep(4)
shot('edit-1-page')
if not has_id('btn_done'):fail('the editor did not open')
for rid in ('tab_adjust','tab_crop','tab_rotate','tab_filters'):
    if not has_id(rid):fail('tool tab missing at the bottom: '+rid)
for lab in ('السطوع','الإضاءة','التباين','التشبع','درجة اللون','الظلال'):
    if not has_text(lab):fail('adjustment chip missing: '+lab)

box=tuple(bounds('image'))
m0=mean_of('screenshots/edit-1-page.png',box);s0=sat_of('screenshots/edit-1-page.png',box)
print('preview before  luminance %.1f saturation %.1f'%(m0,s0))

# The tick slider runs left to right: drag towards the right edge to raise the value.
x1,y1,x2,y2=bounds('ruler');cy=(y1+y2)//2
shell('input','swipe',str((x1+x2)//2),str(cy),str(x2-4),str(cy),'600')
time.sleep(1.5)
shot('edit-2-brightness')
m1=mean_of('screenshots/edit-2-brightness.png',box)
print('after brightness luminance %.1f'%m1)
if m1<=m0+4:fail('the preview did not brighten with the slider (%.1f -> %.1f)'%(m0,m1))

tap_id('btn_undo');time.sleep(1.5);shot('edit-3-undo')
m2=mean_of('screenshots/edit-3-undo.png',box)
print('after undo      luminance %.1f'%m2)
if abs(m2-m0)>3:fail('undo did not restore the photo (%.1f vs %.1f)'%(m2,m0))
tap_id('btn_redo');time.sleep(1.5);shot('edit-4-redo')
m3=mean_of('screenshots/edit-4-redo.png',box)
print('after redo      luminance %.1f'%m3)
if m3<=m0+4:fail('redo did not bring the change back (%.1f)'%m3)
desc=[n.get('content-desc') for n in ui() if n.get('resource-id')==PKG+':id/ruler']
print('capsule value',desc)
if not desc or '+100' not in (desc[0] or ''):fail('the capsule does not carry the value: %s'%desc)

# The reset icon at the start of the capsule clears the parameter.
x1,y1,x2,y2=bounds('ruler');cy=(y1+y2)//2
shell('input','tap',str(x1+30),str(cy));time.sleep(1.5);shot('edit-4b-reset')
m4=mean_of('screenshots/edit-4b-reset.png',box)
print('after reset     luminance %.1f'%m4)
if abs(m4-m0)>3:fail('the capsule reset did not clear the adjustment (%.1f vs %.1f)'%(m4,m0))
# Put the brightness back up for the rest of the checks.
shell('input','swipe',str((x1+x2)//2),str(cy),str(x2-4),str(cy),'600');time.sleep(1.5)

# Filters tab: mono must remove the colour.
tap_id('tab_filters');time.sleep(1.5);shot('edit-5-filters')
for lab in ('بدون','حيوي','دافئ','بارد','أبيض وأسود','باهت'):
    if not has_text(lab):fail('filter chip missing: '+lab)
tap_text('أبيض وأسود');time.sleep(1.5);shot('edit-6-mono')
s1=sat_of('screenshots/edit-6-mono.png',box)
print('after mono      saturation %.1f'%s1)
if s1>8:fail('the mono filter did not remove the colour (saturation %.1f)'%s1)

# Crop tab: the ratio chips, and a square crop that must show up in the saved file.
tap_id('tab_crop');time.sleep(1.5);shot('edit-7-crop')
for lab in ('حر','1:1','4:3','3:4','16:9'):
    if not has_text(lab):fail('aspect chip missing: '+lab)
tap_text('1:1');time.sleep(1.5);shot('edit-8-square')

tap_id('btn_done');time.sleep(6)
shot('edit-9-saved')
listing=shell('ls','/sdcard/DCIM/Camera')
print('folder',listing)
made=sorted([f for f in listing.split() if f.startswith('edited_')])
if not made:fail('no edited_*.jpg was written: '+listing)

adb('pull','/sdcard/DCIM/Camera/EditTest.jpg','/tmp/orig.jpg')
adb('pull','/sdcard/DCIM/Camera/'+made[-1],'/tmp/edited.jpg')
o=I.open('/tmp/orig.jpg');e=I.open('/tmp/edited.jpg')
mo=ImageStat.Stat(o.convert('L')).mean[0];me=ImageStat.Stat(e.convert('L')).mean[0]
print('saved %dx%d, luminance original %.1f saved %.1f'%(e.size[0],e.size[1],mo,me))
if me<mo+4:fail('the saved copy is not brighter than the original (%.1f vs %.1f)'%(me,mo))
ratio=e.size[0]/e.size[1]
print('saved aspect %.3f'%ratio)
if abs(ratio-1.0)>0.06:fail('the 1:1 crop did not reach the saved file (aspect %.2f)'%ratio)
small=e.convert('RGB').resize((60,60));px=list(small.getdata())
saved_sat=sum(max(p)-min(p) for p in px)/len(px)
print('saved saturation %.1f'%saved_sat)
if saved_sat>8:fail('the mono filter did not reach the saved file (saturation %.1f)'%saved_sat)
print('PASS editor: tabs, slider, undo/redo, filters and crop all reach the saved file')
