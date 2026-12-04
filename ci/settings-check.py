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
 x,y=center(n);shell('input','tap',str(x),str(y));time.sleep(1.2)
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
 open('screenshots/settings-logcat.txt','w').write(adb('logcat','-d','-s','FaceScanner:V','AndroidRuntime:E','System.err:V'))
 shot('settings-failure');raise SystemExit('SETTINGS CHECK FAILED: '+msg)
def search(term):
 tap_id('btn_search_main');time.sleep(1)
 tap_id('search_input')
 shell('input','text',term);time.sleep(2.5)
def close_search():
 ns=[n for n in ui() if n.get('resource-id')==PKG+':id/btn_search_close']
 if ns:tap(ns[0])

T={'en':dict(skip='Skip',photos='Photos',folders='Folders',empty='No photos or videos',settings='Settings',
             excluded='Excluded folders',count='1 items',excluded_empty='No excluded folders',
             hide='Hide',show='Show',scan='Scan new photos for face sorting',about='About',system='System app settings'),
   'ar':dict(skip='تخطي',photos='الصور',folders='المجلدات',empty='لا توجد صور أو فيديوهات',settings='الإعدادات',
             excluded='المجلدات المستثناة',count='1 عنصر',excluded_empty='لا توجد مجلدات مستثناة',
             hide='إخفاء',show='إظهار',scan='فحص الصور الجديدة لفرز الوجوه',about='حول التطبيق',system='إعدادات التطبيق في النظام')}

shell('wm','density','160');shell('wm','size','393x851');time.sleep(2)
shell('cmd','uimode','night','no')
adb('install','-r','app.apk')

# Two fixtures in their own bucket, so exclusion is exercised on exactly these.
import struct,zlib
def png(rgb):
 def chunk(t,d):return struct.pack('>I',len(d))+t+d+struct.pack('>I',zlib.crc32(t+d)&0xffffffff)
 row=bytes([0])+bytes(rgb)*160
 return b'\x89PNG\r\n\x1a\n'+chunk(b'IHDR',struct.pack('>IIBBBBB',160,160,8,2,0,0,0))+chunk(b'IDAT',zlib.compress(row*160))+chunk(b'IEND',b'')

for lang,t in T.items():
 shell('pm','clear',PKG)
 shell('rm','-rf','/sdcard/Pictures/ExcludeTest')
 shell('cmd','locale','set-app-locales',PKG,'--user','0','--locales',lang)
 launch();tap_text(t['skip'])
 shell('pm','grant',PKG,'android.permission.READ_MEDIA_IMAGES');shell('pm','grant',PKG,'android.permission.READ_MEDIA_VIDEO')
 shell('mkdir','-p','/sdcard/Pictures/ExcludeTest')
 for i in range(2):
  open('/tmp/exf.png','wb').write(png((200,i*90,80)))
  remote=f'/sdcard/Pictures/ExcludeTest/ExcludeTest-{i}.png';adb('push','/tmp/exf.png',remote)
  shell('am','broadcast','-a','android.intent.action.MEDIA_SCANNER_SCAN_FILE','-d','file://'+remote)
 time.sleep(2)
 shell('am','force-stop',PKG);launch();time.sleep(2)

 # The fixtures appear in the Photos tab search before exclusion.
 search('ExcludeTest')
 if has_text(t['empty']):fail('fixtures missing from Photos search before exclusion')
 close_search()

 # Long-press the folder in the Folders tab and hide it (menu, then confirm).
 tap_text(t['folders']);time.sleep(2)
 if not has_text('ExcludeTest'):fail('fixture folder missing from Folders tab')
 longpress_text('ExcludeTest')
 tap_text(t['hide']);time.sleep(1)
 tap_text(t['hide']);time.sleep(1.5)

 # Photos tab no longer finds them.
 tap_text(t['photos']);time.sleep(2)
 search('ExcludeTest')
 if not has_text(t['empty']):fail('excluded folder still appears in Photos search')
 shot(f'settings-{lang}-photos-hidden')
 close_search()

 # Overflow -> Settings: all four rows, excluded subtitle shows the count.
 tap_id('btn_more');time.sleep(1);tap_text(t['settings']);time.sleep(1.5)
 for label in (t['excluded'],t['scan'],t['about'],t['system']):
  if not has_text(label):fail('settings row missing: '+label)
 if not has_text(t['count']):fail('excluded count subtitle missing: '+t['count'])
 shot(f'settings-{lang}')

 # Excluded folders page lists the folder; tapping it offers to show it again.
 tap_text(t['excluded']);time.sleep(1.5)
 if not has_text('ExcludeTest'):fail('excluded folder missing from management page')
 shot(f'settings-{lang}-excluded')
 tap_text('ExcludeTest');time.sleep(1)
 tap_text(t['show']);time.sleep(1.5)
 if not has_text(t['excluded_empty']):fail('folder still listed after unexclude')
 shot(f'settings-{lang}-excluded-empty')

 # Back to the Photos tab: the fixtures are visible again.
 tap_id('btn_back');time.sleep(1);tap_id('btn_back');time.sleep(1.5)
 tap_text(t['photos']);time.sleep(2)
 search('ExcludeTest')
 if has_text(t['empty']):fail('folder still hidden after unexclude')
 shot(f'settings-{lang}-restored')
 close_search()

# Dark-mode look of the settings page (Arabic).
shell('cmd','locale','set-app-locales',PKG,'--user','0','--locales','ar')
shell('cmd','uimode','night','yes')
shell('am','force-stop',PKG);launch();time.sleep(2)
tap_id('btn_more');time.sleep(1);tap_text('الإعدادات');time.sleep(1.5)
shot('settings-ar-night-yes')
shell('cmd','uimode','night','no')
print('PASS settings: folder exclusion, settings page, excluded-folder management, restore')
