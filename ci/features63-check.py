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
def longpress_text(label,ms=900):
 ns=[n for n in ui() if n.get('text')==label];assert ns,'Missing '+label
 x,y=center(ns[0]);shell('input','swipe',str(x),str(y),str(x),str(y),str(ms));time.sleep(1.2)
def has_text(label):return any(n.get('text')==label for n in ui())
def shot(name):
 os.makedirs('screenshots',exist_ok=True)
 with open('screenshots/'+name+'.png','wb') as f:subprocess.run(['adb','exec-out','screencap','-p'],stdout=f,check=True)
def launch():
 shell('input','keyevent','4');shell('input','keyevent','3')
 shell('am','start','-W','-n',PKG+'/.ui.main.MainActivity');time.sleep(3)
def fail(msg):
 os.makedirs('screenshots',exist_ok=True)
 open('screenshots/f63-logcat.txt','w').write(adb('logcat','-d','-s','AndroidRuntime:E','System.err:V','EditMedia:V'))
 shot('f63-failure');raise SystemExit('FEATURES63 CHECK FAILED: '+msg)
def search(term):
 tap_id('btn_search_main');time.sleep(1)
 tap_id('search_input')
 shell('input','text',term);time.sleep(2.5)
def close_search():
 ns=[n for n in ui() if n.get('resource-id')==PKG+':id/btn_search_close']
 if ns:tap(ns[0])
def top(n):return int(re.findall(r'\d+',n.get('bounds'))[1])

T=dict(skip='تخطي',photos='الصور',folders='المجلدات',videos='الفيديو',empty='لا توجد صور أو فيديوهات',
       empty_videos='لا توجد فيديوهات',fav='المفضلة',newest='الأحدث أولاً',pin='تثبيت في الأعلى',hide='إخفاء',
       settings='الإعدادات',excluded='المجلدات المستثناة',show='إظهار',wallpaper='تعيين كخلفية',
       fav_on='إزالة من المفضلة')

shell('wm','density','160');shell('wm','size','393x851');time.sleep(2)
shell('cmd','uimode','night','no')
adb('install','-r','app.apk')

# Fixtures: two images in bucket PinTest (names do not contain the folder name),
# and one video in bucket VidTest.
import struct,zlib
def png(rgb):
 def chunk(t,d):return struct.pack('>I',len(d))+t+d+struct.pack('>I',zlib.crc32(t+d)&0xffffffff)
 row=bytes([0])+bytes(rgb)*160
 return b'\x89PNG\r\n\x1a\n'+chunk(b'IHDR',struct.pack('>IIBBBBB',160,160,8,2,0,0,0))+chunk(b'IDAT',zlib.compress(row*160))+chunk(b'IEND',b'')
shell('mkdir','-p','/sdcard/Pictures/PinTest','/sdcard/Movies/VidTest')
shell('pm','clear',PKG)
# A short real video recorded on the device itself (no ffmpeg on the runner).
shell('screenrecord','--time-limit','2','--size','320x240','/sdcard/Movies/VidTest/bravo.mp4')
time.sleep(1)
shell('cmd','locale','set-app-locales',PKG,'--user','0','--locales','ar')
launch();tap_text(T['skip'])
shell('pm','grant',PKG,'android.permission.READ_MEDIA_IMAGES');shell('pm','grant',PKG,'android.permission.READ_MEDIA_VIDEO')
for i in range(2):
 open('/tmp/f63.png','wb').write(png((40,120+i*60,200)))
 remote=f'/sdcard/Pictures/PinTest/alpha-{i}.png';adb('push','/tmp/f63.png',remote)
 shell('am','broadcast','-a','android.intent.action.MEDIA_SCANNER_SCAN_FILE','-d','file://'+remote)
shell('am','broadcast','-a','android.intent.action.MEDIA_SCANNER_SCAN_FILE','-d','file:///sdcard/Movies/VidTest/bravo.mp4')
time.sleep(2)
shell('am','force-stop',PKG);launch();time.sleep(2)

# 1. Folder-name search: "PinTest" matches the bucket, not the file names.
search('PinTest')
if has_text(T['empty']):fail('folder-name search found nothing')
shot('f63-search-folder')

# 2. Heart in the viewer, favorites in the sort button.
ns=[n for n in ui() if n.get('resource-id')==PKG+':id/thumb']
if not ns:fail('no grid tile to open')
tap(ns[0]);time.sleep(2)
shot('f63-viewer')
tap_id('btn_fav');time.sleep(2)
ns=[n for n in ui() if (n.get('resource-id') or '').endswith(('permission_allow_button','button1')) or n.get('text') in ('Allow','السماح','السماح للتطبيق')]
if ns:tap(ns[0]);time.sleep(2)
ns=[n for n in ui() if n.get('resource-id')==PKG+':id/btn_fav']
if not ns or ns[0].get('content-desc')!=T['fav_on']:fail('heart did not turn on')
shot('f63-faved')

# 3. Wallpaper from the viewer overflow: the destination must be a wallpaper
# cropper, or (unsupported device) our fallback toast - never an unrelated app.
tap_id('btn_more');time.sleep(1)
shot('f63-viewer-menu')
tap_text(T['wallpaper']);time.sleep(1.5)
shot('f63-wallpaper')
pkgs={n.get('package') for n in ui()}-{None}
if pkgs<={PKG}:
    if not has_text('لا يوجد تطبيق لتعيين الخلفية'):fail('wallpaper: no cropper and no fallback toast')
    print('wallpaper: no cropper on this emulator, fallback toast shown')
else:
    pkg=next(p for p in pkgs if p!=PKG)
    if any(bad in pkg for bad in ('contacts','dialer','email','messenger')):fail('wallpaper handed off to unrelated app '+pkg)
    if not any(good in pkg for good in ('wallpaper','launcher','photos','theme','crop')):fail('wallpaper opened unexpected '+pkg)
    print('wallpaper cropper: '+pkg)
shell('input','keyevent','4');time.sleep(1.5)
ns=[n for n in ui() if n.get('resource-id')==PKG+':id/btn_fav']
if ns:shell('input','keyevent','4');time.sleep(1.5)

# Back on the grid: favorites filter via the sort button.
close_search()
tap_id('btn_sort');time.sleep(1)
shot('f63-sort-dialog')
tap_text(T['fav']);time.sleep(2.5)
if has_text(T['empty']):fail('favorites filter shows nothing after heart')
shot('f63-favorites-view')
tap_id('btn_sort');time.sleep(1)
tap_text(T['newest']);time.sleep(2.5)

# 4. Exclusion also covers the Videos tab.
tap_text(T['videos']);time.sleep(2.5)
if has_text(T['empty_videos']):fail('fixture video missing from Videos tab')
tap_text(T['folders']);time.sleep(2)
if not has_text('VidTest'):fail('VidTest folder missing')
longpress_text('VidTest')
tap_text(T['hide']);time.sleep(1)
tap_text(T['hide']);time.sleep(1.5)
tap_text(T['videos']);time.sleep(2.5)
if not has_text(T['empty_videos']):fail('excluded folder still visible in Videos tab')
shot('f63-videos-hidden')
# Restore it through the settings page.
tap_id('btn_more');time.sleep(1);tap_text(T['settings']);time.sleep(1.5)
tap_text(T['excluded']);time.sleep(1.5)
tap_text('VidTest');time.sleep(1)
tap_text(T['show']);time.sleep(1.5)
tap_id('btn_back');time.sleep(1);tap_id('btn_back');time.sleep(1.5)

# 5. Pin a folder to the top.
tap_text(T['folders']);time.sleep(2)
longpress_text('PinTest');time.sleep(1)
shot('f63-folder-menu')
tap_text(T['pin']);time.sleep(2)
ns=[n for n in ui() if n.get('resource-id')==PKG+':id/name' and n.get('text')]
pin=[n for n in ns if n.get('text')=='PinTest']
if not pin or not all(top(pin[0])<=top(n) for n in ns):fail('pinned folder is not on top')
shot('f63-pinned')
print('PASS features63: folder search, favorites, wallpaper entry, videos exclusion, pin')
