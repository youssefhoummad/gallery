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
 for _ in range(3):
  if center(ns[0])[1]<=620:break
  shell('input','swipe','200','600','200','250','300');time.sleep(1)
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
       empty_videos='لا توجد فيديوهات',fav='المفضلة فقط',size='الحجم',newest='الأحدث أولاً',pin='تثبيت في الأعلى',hide='إخفاء',
       settings='الإعدادات',excluded='المجلدات المستثناة',show='إظهار',wallpaper='تعيين كخلفية',
       fav_on='إزالة من المفضلة',fav_add='إضافة إلى المفضلة',info='معلومات')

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
shell('mkdir','-p','/sdcard/Pictures/PinTest','/sdcard/Movies/VidTest','/sdcard/Pictures/Screenshots')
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
open('/tmp/f63.png','wb').write(png((200,90,60)))
adb('push','/tmp/f63.png','/sdcard/Pictures/Screenshots/Screenshot_20260101-120000.png')
shell('am','broadcast','-a','android.intent.action.MEDIA_SCANNER_SCAN_FILE','-d','file:///sdcard/Pictures/Screenshots/Screenshot_20260101-120000.png')
# A screenshot that lost its name and folder: only its exact screen size gives it away.
shell('mkdir','-p','/sdcard/Pictures/MovedShots')
with open('/tmp/f70cap.png','wb') as f:subprocess.run(['adb','exec-out','screencap','-p'],stdout=f,check=True)
adb('push','/tmp/f70cap.png','/sdcard/Pictures/MovedShots/IMG_20261206_120000.png')
shell('am','broadcast','-a','android.intent.action.MEDIA_SCANNER_SCAN_FILE','-d','file:///sdcard/Pictures/MovedShots/IMG_20261206_120000.png')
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
ns=[n for n in ui() if n.get('resource-id') in (PKG+':id/btn_fav',PKG+':id/btn_info',PKG+':id/btn_edit')]
if ns:fail('heart/info icons still in the viewer top bar')
tap_id('btn_more');time.sleep(1)
shot('f63-menu-before')
if not has_text('تحرير'):fail('edit entry missing from the viewer menu')
tap_text(T['fav_add']);time.sleep(2)
ns=[n for n in ui() if (n.get('resource-id') or '').endswith(('permission_allow_button','button1')) or n.get('text') in ('Allow','السماح','السماح للتطبيق')]
if ns:tap(ns[0]);time.sleep(2)
tap_id('btn_more');time.sleep(1)
if not has_text(T['fav_on']):fail('menu does not show remove-from-favorites after faving')
shot('f63-faved')
shell('input','keyevent','4');time.sleep(1)

tap_id('btn_more');time.sleep(1)
tap_text(T['info']);time.sleep(1.5)
if not [n for n in ui() if n.get('resource-id')==PKG+':id/edit_date' or n.get('resource-id')==PKG+':id/btn_edit_info']:fail('info sheet did not open from the menu')
shot('f63-info-from-menu')
shell('input','keyevent','4');time.sleep(1.5)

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
ns=[n for n in ui() if n.get('resource-id')==PKG+':id/btn_more']
if ns:shell('input','keyevent','4');time.sleep(1.5)

# Back on the grid: favorites filter via the sort button.
close_search()
def thumbs():return len([n for n in ui() if n.get('resource-id')==PKG+':id/thumb'])
all_count=thumbs()
tap_id('btn_sort');time.sleep(1)
shot('f63-sort-dialog')
# Favorites is a checkbox that stays open next to the sort options.
tap_text(T['fav']);time.sleep(1.5)
if not has_text(T['size']):fail('sort dialog closed after ticking favorites (should stay open)')
shot('f63-sort-dialog-fav')
tap_text(T['size']);time.sleep(2.5)
fav_count=thumbs()
if fav_count==0:fail('favorites filter shows nothing after heart')
if fav_count>=all_count:fail('favorites filter did not narrow the grid (%d of %d)'%(fav_count,all_count))
shot('f63-favorites-view')
# Reopen: favorites still ticked and the chosen sort is combined with it.
tap_id('btn_sort');time.sleep(1)
shot('f63-sort-dialog-combined')
tap_text(T['fav']);time.sleep(1.5)
tap_text(T['newest']);time.sleep(2.5)
if thumbs()!=all_count:fail('unticking favorites did not restore the full grid')

# 4. Exclusion also covers the Videos tab.
tap_text(T['videos']);time.sleep(2.5)
if has_text(T['empty_videos']):fail('fixture video missing from Videos tab')
tap_id('btn_sort');time.sleep(1)
shot('f66-videos-sort-dialog')
if not has_text(T['fav']):fail('favorites filter missing from the Videos sort dialog')
shell('input','keyevent','4');time.sleep(1)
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
ns=[n for n in ui() if n.get('resource-id')==PKG+':id/name' and n.get('text') and n.get('text') not in ('سيلفي','أشخاص','لقطات شاشة','المفضلة')]
pin=[n for n in ns if n.get('text')=='PinTest']
if not pin or not all(top(pin[0])<=top(n) for n in ns):fail('pinned folder is not on top')
if not [n for n in ui() if n.get('text')=='PinTest' and 'مثبّت' in (n.get('content-desc') or '')]:fail('pinned folder has no pin marker')
shot('f63-pinned')
tap_id('btn_more');time.sleep(1)
for lab in (T['settings'],'حول التطبيق','اللغة','دليل الاستخدام'):
    if not has_text(lab):fail('main menu entry missing: '+lab)
shot('f65-main-menu')
shell('input','keyevent','4');time.sleep(1)

# 6. Collections in the Folders tab (batch 67).
tap_text(T['folders']);time.sleep(2)
shot('f68-collections-row')
for lab in ('سيلفي','أشخاص','لقطات شاشة','المفضلة'):
    if not has_text(lab):fail('collection missing in Folders tab: '+lab)
tap_text('لقطات شاشة');time.sleep(2.5)
shot('f67-collection-screenshots')
if thumbs()<2:fail('Screenshots collection misses the renamed screenshot')
shell('input','keyevent','4');time.sleep(1.5)
tap_text('المفضلة');time.sleep(2.5)
shot('f67-collection-favorites')
if thumbs()<1:fail('Favorites collection is empty')
shell('input','keyevent','4');time.sleep(1.5)

# 6b. Manual tag: file a normal photo into the Screenshots collection by hand, then undo.
tap_text('PinTest');time.sleep(2)
ns=[n for n in ui() if n.get('resource-id')==PKG+':id/thumb']
assert ns,'no thumbs in PinTest'
x,y=center(ns[0]);shell('input','swipe',str(x),str(y),str(x),str(y),'900');time.sleep(1.5)
tap_id('btn_tag_screens');time.sleep(1.5)
shell('input','keyevent','4');time.sleep(1.5)
tap_text('لقطات شاشة');time.sleep(2.5)
shot('f70-screenshots-manual')
if thumbs()<3:fail('manual tag did not add the photo to Screenshots')
ns=[n for n in ui() if n.get('resource-id')==PKG+':id/thumb']
x,y=center(ns[-1]);shell('input','swipe',str(x),str(y),str(x),str(y),'900');time.sleep(1.5)
tap_id('btn_tag_screens');time.sleep(1.5)
if thumbs()!=2:fail('manual tag removal did not drop the photo')
shell('input','keyevent','4');time.sleep(1.5)
# 6b2. Removing an auto-detected screenshot must really drop it (batch 74), and the tag
# button shows the struck phone for screenshots, the plain phone otherwise.
tap_text('لقطات شاشة');time.sleep(2.5)
before=thumbs()
ns=[n for n in ui() if n.get('resource-id')==PKG+':id/thumb']
x,y=center(ns[0]);shell('input','swipe',str(x),str(y),str(x),str(y),'900');time.sleep(2.5)
ns=[n for n in ui() if n.get('resource-id')==PKG+':id/btn_tag_screens']
assert ns,'tag button missing'
if ns[0].get('content-desc')!='إزالة من لقطات الشاشة':fail('tag button is not the struck icon on a screenshot: %s'%ns[0].get('content-desc'))
shot('f74-tag-remove-icon')
tap(ns[0]);time.sleep(2)
if thumbs()!=before-1:fail('removing an auto-detected screenshot did not drop it (%d of %d)'%(thumbs(),before))
shell('input','keyevent','4');time.sleep(1.5)
# File it back by hand from its folder (newest item = the MovedShots capture).
tap_text('MovedShots');time.sleep(2)
ns=[n for n in ui() if n.get('resource-id')==PKG+':id/thumb']
assert ns,'no thumbs in MovedShots'
x,y=center(ns[0]);shell('input','swipe',str(x),str(y),str(x),str(y),'900');time.sleep(2.5)
ns=[n for n in ui() if n.get('resource-id')==PKG+':id/btn_tag_screens']
if ns[0].get('content-desc')!='إضافة إلى لقطات الشاشة':fail('tag button is not the plain icon on a non-screenshot: %s'%ns[0].get('content-desc'))
tap(ns[0]);time.sleep(2)
shell('input','keyevent','4');time.sleep(1.5)
tap_text('لقطات شاشة');time.sleep(2.5)
if thumbs()!=before:fail('re-tagging did not restore the collection (%d of %d)'%(thumbs(),before))
shell('input','keyevent','4');time.sleep(1.5)
# 6c. Diagnostics report (batch 71).
tap_id('btn_more');time.sleep(1);tap_text(T['settings']);time.sleep(1.5)
tap_text('تشخيص');time.sleep(4)
shot('f71-diagnostics')
if not any('المجموعة النهائية' in (n.get('text') or '') for n in ui()):fail('diagnostics report missing')
# The version comes from the build file, so a version bump never fails this check.
import re as _re
VN=_re.search(r'versionName\s+"([^"]+)"',open('app/build.gradle').read()).group(1)
if not any(VN in (n.get('text') or '') for n in ui()):fail('diagnostics missing version '+VN)
shell('input','keyevent','4');time.sleep(1)
tap_id('btn_back');time.sleep(1.5)

# 6d. Excluded folders must not empty the smart collections (batches 72-73):
# neither the collection screen nor the collections-row count may drop.
tap_text(T['photos']);time.sleep(2.5)
pre=thumbs()
tap_text(T['folders']);time.sleep(2)
longpress_text('MovedShots');time.sleep(1)
tap_text(T['hide']);time.sleep(1)
tap_text(T['hide']);time.sleep(1.5)
longpress_text('Screenshots');time.sleep(1)
tap_text(T['hide']);time.sleep(1)
tap_text(T['hide']);time.sleep(1.5)
# With both folders hidden the main Photos grid drops exactly their two items.
tap_text(T['photos']);time.sleep(2.5)
if thumbs()!=pre-2:fail('hidden folders still leak into the Photos grid (%d of %d)'%(thumbs(),pre))
shot('f73-photos-hidden')
tap_text(T['folders']);time.sleep(2)
def cx(n):
    b=re.findall(r'\d+',n.get('bounds'));return (int(b[0])+int(b[2]))//2
tile=[n for n in ui() if n.get('resource-id')==PKG+':id/col_name' and n.get('text')=='لقطات شاشة']
if not tile:fail('screenshots tile missing from the collections row')
cnt=[c for c in ui() if c.get('resource-id')==PKG+':id/col_count' and abs(cx(c)-cx(tile[0]))<60]
got=re.sub(r'\D','',cnt[0].get('text') or '') if cnt else ''
if not got or int(got)<2:fail('screenshots tile count dropped after hiding folders: '+(cnt[0].get('text') if cnt else 'none'))
tap_text('لقطات شاشة');time.sleep(2.5)
if thumbs()<2:fail('excluding folders emptied the Screenshots collection screen')
# Opening a photo from inside the collection must work even while its folder is hidden.
ns=[n for n in ui() if n.get('resource-id')==PKG+':id/thumb']
assert ns,'no thumbs in the collection'
tap(ns[0]);time.sleep(2.5)
if not [n for n in ui() if n.get('resource-id')==PKG+':id/pager']:fail('viewer did not open a photo from the hidden-folder collection')
shot('f73-viewer-from-hidden')
shell('input','keyevent','4');time.sleep(1.5)
if thumbs()<2:fail('did not return to the collection grid')
shell('input','keyevent','4');time.sleep(1.5)
tap_id('btn_more');time.sleep(1);tap_text(T['settings']);time.sleep(1.5)
tap_text(T['excluded']);time.sleep(1.5)
tap_text('MovedShots');time.sleep(1)
tap_text(T['show']);time.sleep(1.5)
tap_text('Screenshots');time.sleep(1)
tap_text(T['show']);time.sleep(1.5)
tap_id('btn_back');time.sleep(1);tap_id('btn_back');time.sleep(1.5)

# 7. Group by month / year in the Photos tab.
tap_text(T['photos']);time.sleep(2.5)
tap_id('btn_group');time.sleep(1)
shot('f67-group-dialog')
tap_text('حسب الشهر');time.sleep(2.5)
shot('f67-group-month')
cards=[n for n in ui() if n.get('resource-id')==PKG+':id/group_label']
if not cards:fail('month cards missing')
print('month card:',cards[0].get('text'))
tap(cards[0]);time.sleep(2.5)
shot('f67-group-month-open')
if thumbs()<1:fail('month card opened an empty grid')
shell('input','keyevent','4');time.sleep(1.5)
tap_id('btn_group');time.sleep(1);tap_text('حسب السنة');time.sleep(2.5)
shot('f67-group-year')
cards=[n for n in ui() if n.get('resource-id')==PKG+':id/group_label']
if not cards:fail('year cards missing')
print('year card:',cards[0].get('text'))
tap_id('btn_group');time.sleep(1);tap_text('الكل');time.sleep(2.5)
if thumbs()<1:fail('back to all shows no grid')
shot('f67-group-all')
print('PASS features67: collections, group by month/year')
print('PASS features63: folder search, favorites, wallpaper entry, videos exclusion, pin')
