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
def shot(name):
 os.makedirs('screenshots',exist_ok=True)
 with open('screenshots/'+name+'.png','wb') as f:subprocess.run(['adb','exec-out','screencap','-p'],stdout=f,check=True)
def fail(msg):
 os.makedirs('screenshots',exist_ok=True)
 open('screenshots/wallpaper-logcat.txt','w').write(adb('logcat','-d','-s','Wallpaper:V','AndroidRuntime:E','System.err:V'))
 shot('wall-failure');raise SystemExit('WALLPAPER CHECK FAILED: '+msg)
def launch():
 shell('input','keyevent','4');shell('input','keyevent','3')
 shell('am','start','-W','-n',PKG+'/.ui.main.MainActivity');time.sleep(3)

from PIL import Image
Image.new('RGB',(1200,1600),(90,140,200)).save('/tmp/w.jpg',quality=90)

shell('wm','density','160');shell('wm','size','393x851');time.sleep(2)
adb('install','-r','app.apk')
shell('pm','clear',PKG)
shell('mkdir','-p','/sdcard/DCIM/Camera')
adb('push','/tmp/w.jpg','/sdcard/DCIM/Camera/WallTest.jpg')
shell('am','broadcast','-a','android.intent.action.MEDIA_SCANNER_SCAN_FILE','-d','file:///sdcard/DCIM/Camera/WallTest.jpg')
time.sleep(2)
shell('cmd','locale','set-app-locales',PKG,'--user','0','--locales','ar')
launch()
if has_text('تخطي'):tap_text('تخطي')
shell('pm','grant',PKG,'android.permission.READ_MEDIA_IMAGES')
shell('pm','grant',PKG,'android.permission.READ_MEDIA_VIDEO')
time.sleep(2);shell('am','force-stop',PKG);launch();time.sleep(2)

# His phone has no system wallpaper cropper, which is why the app used to answer
# "لا يوجد تطبيق لتعيين الخلفية". Remove the emulator's cropper to reproduce that.
out=shell('pm','disable-user','--user','0','com.android.wallpapercropper')
print('disable cropper:',out)
if 'new state' not in out and 'disabled' not in out.lower():
 out2=shell('pm','disable','--user','0','com.android.wallpapercropper')
 print('disable cropper (retry):',out2)
time.sleep(1)

before=shell('dumpsys','wallpaper')

ns=[n for n in ui() if n.get('resource-id')==PKG+':id/thumb']
if not ns:fail('no photo tile to open')
tap(ns[0]);time.sleep(2.5)
tap_id('btn_more');time.sleep(1)
tap_text('تعيين كخلفية');time.sleep(2)
shot('wall-1-dialog')
if not has_text('الشاشة الرئيسية'):
 log=adb('logcat','-d','-s','Wallpaper:V')
 print('LOG',log)
 fail('no fallback dialog: the system cropper still answered, or the menu entry did not fire')
for lab in ('الشاشة الرئيسية','شاشة القفل','الاثنان'):
 if not has_text(lab):fail('fallback dialog is missing the option '+lab)
tap_text('الاثنان');time.sleep(5)
shot('wall-2-after')
after=shell('dumpsys','wallpaper')
os.makedirs('screenshots',exist_ok=True)
open('screenshots/wallpaper-before.txt','w').write(before)
open('screenshots/wallpaper-after.txt','w').write(after)
print('BEFORE',before[:400]);print('AFTER',after[:400])
log=adb('logcat','-d','-s','Wallpaper:V')
print('LOG',log)
if 'setBitmap failed' in log:fail('setBitmap failed: '+log)
if before==after:fail('the wallpaper state did not change after choosing الاثنان')
shell('pm','enable','--user','0','com.android.wallpapercropper')
print('PASS wallpaper set without a system cropper')
