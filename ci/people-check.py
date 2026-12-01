import subprocess,time,os,re,xml.etree.ElementTree as ET,glob,sys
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
def shot(name):
 os.makedirs('screenshots',exist_ok=True)
 with open('screenshots/'+name+'.png','wb') as f:subprocess.run(['adb','exec-out','screencap','-p'],stdout=f,check=True)
def launch():
 shell('input','keyevent','4');shell('input','keyevent','3')
 shell('am','start','-W','-n',PKG+'/.ui.main.MainActivity');time.sleep(3)
def fail(msg):
 os.makedirs('screenshots',exist_ok=True)
 open('screenshots/people-logcat.txt','w').write(adb('logcat','-d','-s','FaceScanner:V','AndroidRuntime:E','System.err:V','ORT:V','onnxruntime:V','DEBUG:V'))
 shot('people-failure');raise SystemExit('PEOPLE CHECK FAILED: '+msg)
shell('wm','density','160');shell('wm','size','393x851');time.sleep(2)
shell('cmd','uimode','night','no')
adb('install','-r','app.apk')
files=sorted(glob.glob('ci/faces/*.jpg'));assert len(files)==18,len(files)
T={'en':dict(menu='People',skip='Skip',name='Name',save='Save',pat=r'^(\d+) photos$',unn='Unnamed'),
   'ar':dict(menu='الأشخاص',skip='تخطي',name='تسمية',save='حفظ',pat=r'^(\d+) صورة$',unn='بدون اسم')}
for lang,t in T.items():
 shell('pm','clear',PKG)
 shell('rm','-f','/sdcard/DCIM/Face-*.jpg')
 shell('cmd','locale','set-app-locales',PKG,'--user','0','--locales',lang)
 launch();tap_text(t['skip'])
 shell('pm','grant',PKG,'android.permission.READ_MEDIA_IMAGES');shell('pm','grant',PKG,'android.permission.READ_MEDIA_VIDEO')
 for f in files:
  remote='/sdcard/DCIM/Face-'+os.path.basename(f);adb('push',f,remote)
  shell('am','broadcast','-a','android.intent.action.MEDIA_SCANNER_SCAN_FILE','-d','file://'+remote)
 time.sleep(3)
 shell('am','force-stop',PKG);launch();time.sleep(2)
 tap_id('btn_more');shot(f'people-{lang}-menu');tap_text(t['menu'])
 counts=[];deadline=time.time()+420;last=None
 while time.time()<deadline:
  time.sleep(8)
  ns=ui()
  if any('not available' in (n.get('text') or '') or 'تعذر فحص' in (n.get('text') or '') for n in ns):fail('engine reported failure')
  counts=[int(m.group(1)) for n in ns for m in [re.match(t['pat'],n.get('text') or '')] if m]
  scanning=any(('Finding faces' in (n.get('text') or '')) or ('جارٍ البحث' in (n.get('text') or '')) for n in ns)
  if len(counts)>=3 and not scanning:break
 else:fail('timeout, groups=%s'%counts)
 shot(f'people-{lang}-groups')
 print(lang,'groups',counts)
 if sorted(counts)!=[6,6,6]:
  if not(len(counts)==3 and min(counts)>=4):fail('unexpected grouping %s'%counts)
 # Open the first person, name them once.
 tap([n for n in ui() if re.match(t['pat'],n.get('text') or '')][0])
 time.sleep(3);shot(f'people-{lang}-person')
 tap_text(t['name']);time.sleep(1);shell('input','text','Anna');time.sleep(1);shot(f'people-{lang}-rename')
 tap_text(t['save']);time.sleep(2);shot(f'people-{lang}-named')
 assert any(n.get('text')=='Anna' for n in ui()),'name not shown on person screen'
 shell('input','keyevent','4');time.sleep(2)
 assert any(n.get('text')=='Anna' for n in ui()),'name not shown in people list'
 shot(f'people-{lang}-list-named')
print('PASS people grouping en+ar')
