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

from PIL import Image
# A mid-grey gradient: a brightness change is measurable, a crop or rotate is not needed.
img=Image.new('RGB',(900,1200))
px=img.load()
for y in range(1200):
    for x in range(900):
        v=70+int(60*x/900)
        px[x,y]=(v,v,v)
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
if not has_id('btn_rotate'):fail('the editor did not open')

# The adjustment panel: six sliders, opened from the new button.
if has_id('slider_brightness'):fail('the adjustment panel is open before the button was tapped')
tap_text('ضبط');time.sleep(1.5)
shot('edit-2-panel')
for rid in ('slider_brightness','slider_exposure','slider_contrast','slider_saturation','slider_hue','slider_shadows'):
 if not has_id(rid):fail('adjustment slider missing: '+rid)
if not has_id('btn_adjust_reset'):fail('no reset button in the adjustment panel')

from PIL import Image as I, ImageStat
def image_box():
    ns=[n for n in ui() if n.get('resource-id')==PKG+':id/image']
    if not ns:fail('no image view in the editor')
    x1,y1,x2,y2=map(int,re.findall(r'\d+',ns[0].get('bounds')))
    return (x1,y1,x2,y2)
def mean_of(path,box):
    return ImageStat.Stat(I.open(path).convert('L').crop(box)).mean[0]
def slider_bounds():
    ns=[n for n in ui() if n.get('resource-id')==PKG+':id/slider_brightness']
    if not ns:fail('brightness slider disappeared')
    return list(map(int,re.findall(r'\d+',ns[0].get('bounds'))))
def drag(to_right):
    x1,y1,x2,y2=slider_bounds();cy=(y1+y2)//2
    end=x2-6 if to_right else x1+6
    shell('input','swipe',str((x1+x2)//2),str(cy),str(end),str(cy),'500')
    time.sleep(1.5)

box=image_box()
base_shot='screenshots/edit-2-panel.png'
m0=mean_of(base_shot,box)
print('preview before %.1f'%m0)
# The app is RTL, so the slider's low end is on the right: drag left to brighten.
drag(False)
shot('edit-3-brightness')
m1=mean_of('screenshots/edit-3-brightness.png',box)
print('preview after dragging left %.1f'%m1)
if m1<=m0+4:
    drag(True)
    shot('edit-3b-brightness-right')
    m2=mean_of('screenshots/edit-3b-brightness-right.png',box)
    print('preview after dragging right %.1f'%m2)
    if m2<=m0+4:fail('the live preview did not brighten in either direction (%.1f -> %.1f / %.1f)'%(m0,m1,m2))

tap_text('حفظ');time.sleep(5)
shot('edit-4-saved')
listing=shell('ls','/sdcard/DCIM/Camera')
print('folder',listing)
made=sorted([f for f in listing.split() if f.startswith('edited_')])
if not made:fail('no edited_*.jpg was written: '+listing)

adb('pull','/sdcard/DCIM/Camera/EditTest.jpg','/tmp/orig.jpg')
adb('pull','/sdcard/DCIM/Camera/'+made[-1],'/tmp/edited.jpg')
mo=ImageStat.Stat(I.open('/tmp/orig.jpg').convert('L')).mean[0]
me=ImageStat.Stat(I.open('/tmp/edited.jpg').convert('L')).mean[0]
print('mean luminance original %.1f saved %.1f'%(mo,me))
if me<mo+8:fail('the saved copy is not brighter than the original (%.1f vs %.1f)'%(me,mo))
print('PASS brightness adjustment reached the preview and the saved file')
