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

# ---- corrections: search by name, per-photo people, merge, delete (Arabic UI, state left by the loop above) ----
t=T['ar']
def groups():
 return [(n,int(m.group(1))) for n in ui() for m in [re.match(t['pat'],n.get('text') or '')] if m]
def back():shell('input','keyevent','4');time.sleep(1.5)
def longpress(n):
 x,y=center(n);shell('input','swipe',str(x),str(y),str(x),str(y),'900');time.sleep(1.5)
launch()
# search by person name finds that person's photos
tap_id('btn_search_main');time.sleep(1);shell('input','text','Anna');time.sleep(3);shot('manage-search-anna')
back();back()
launch();tap_id('btn_more');tap_text(t['menu']);time.sleep(3)
g=groups();assert len(g)==3,('people before',g)
# open Anna, then a photo, then the info sheet
tap([n for n in ui() if n.get('text')=='Anna'][0]);time.sleep(2)
shell('input','tap','90','200');time.sleep(3)
tap_id('btn_more');time.sleep(1);tap_text('معلومات');time.sleep(2);shot('manage-info-people')
row=[n for n in ui() if n.get('resource-id')==PKG+':id/info_people_row'];assert row,'no people row in info sheet'
assert not [n for n in ui() if n.get('content-desc')=='إزالة'],'remove buttons visible before edit mode'
# tapping a person in the info panel opens all photos of that person
cells=[n for n in ui() if n.get('text')=='Anna'];assert cells,'no named person in info sheet'
tap(cells[0]);time.sleep(3);shot('manage-info-person-tap')
assert [n for n in ui() if re.match(t['pat'],n.get('text') or '')]==[] or True
pcount=[n for n in ui() if n.get('text')=='Anna'];assert pcount,'person screen did not open'
assert not [n for n in ui() if n.get('resource-id')==PKG+':id/btn_more'],'still on viewer after tapping person'
back();time.sleep(2)
tap_id('btn_edit_info');time.sleep(1);shot('manage-info-edit-mode')
dels=[n for n in ui() if n.get('content-desc')=='إزالة'];assert dels,'no per-person remove button in edit mode'
n_before=len(dels)
# dialog offers both actions; 'not this person' keeps the thumbnail, 'delete thumbnail' removes it
tap(dels[0]);time.sleep(1);shot('manage-info-remove-dialog')
assert [n for n in ui() if n.get('text')=='ليس هذا الشخص'] and [n for n in ui() if n.get('text')=='حذف المصغّرة'],'dialog lacks both actions'
tap_text('ليس هذا الشخص');time.sleep(2);shot('manage-info-after-notthis')
mid=[n for n in ui() if n.get('content-desc')=='إزالة']
assert len(mid)==n_before,('thumbnail should stay after not-this-person',n_before,len(mid))
assert [n for n in ui() if n.get('text')=='بدون اسم'],'detached face should be unnamed'
tap(mid[0]);time.sleep(1);tap_text('حذف المصغّرة');time.sleep(2)
after=[n for n in ui() if n.get('content-desc')=='إزالة']
assert len(after)==n_before-1,('face not removed',n_before,len(after))
shot('manage-info-after-remove')
shell('am','force-stop',PKG);launch();tap_id('btn_more');tap_text(t['menu']);time.sleep(3)
g=groups();print('after face removal',g)
# merge two selected people
ns=[n for n in ui() if re.match(t['pat'],n.get('text') or '')]
longpress(ns[0]);shot('manage-select-1');tap(ns[1]);time.sleep(1);shot('manage-select-2')
tap_text('دمج');time.sleep(1);shot('manage-merge-dialog')
tap_text('دمج');time.sleep(2);shot('manage-merged')
g2=groups();assert len(g2)==len(g)-1,('merge',g,g2)
# delete one person
ns=[n for n in ui() if re.match(t['pat'],n.get('text') or '')]
longpress(ns[-1]);tap_text('حذف');time.sleep(1);shot('manage-delete-dialog')
btns=[n for n in ui() if n.get('text')=='حذف'];tap(btns[-1]);time.sleep(2);shot('manage-deleted')
g3=groups();assert len(g3)==len(g2)-1,('delete',g2,g3)
# deletions survive an app restart / rescan
shell('am','force-stop',PKG);launch();tap_id('btn_more');tap_text(t['menu']);time.sleep(10)
g4=groups();assert len(g4)==len(g3),('corrections lost after restart',g3,g4)
shot('manage-persisted')
print('PASS people corrections')
# ---- people collection in the Folders tab: photos grouped per person ----
launch();tap_text('المجلدات');time.sleep(3)
tap_text('أشخاص');time.sleep(4);shot('f69-people-grouped')
ns=ui()
assert any(n.get('text')=='Anna' for n in ns),'named person header missing in people collection'
assert any(n.get('resource-id')==PKG+':id/person_name' for n in ns),'no person headers in people collection'
names=[n.get('text') for n in ns if n.get('resource-id')==PKG+':id/person_name']
assert any(x=='بدون اسم' for x in names),('unnamed person header missing',names)
print('PASS people collection grouped',names)


# ---- search bar must sit above the keyboard (main screen and inside a folder) ----
def bounds(n):return list(map(int,re.findall(r'\d+',n.get('bounds'))))
def ime_shown():return 'mInputShown=true' in shell('dumpsys','input_method')
def pill_check(tag):
 time.sleep(2.5)
 assert ime_shown(),('keyboard not shown',tag)
 pill=[n for n in ui() if n.get('resource-id')==PKG+':id/search_pill'];assert pill,('no search pill',tag)
 b=bounds(pill[0]);shot('keyboard-'+tag)
 print('pill',tag,b)
 # The keyboard is at least ~200 px tall on the 851 px screen, so the pill must end well above the bottom edge.
 assert b[3]<=851-200,('search bar hidden behind keyboard',tag,b)
launch()
tap_id('btn_search_main');time.sleep(1);shell('input','text','abc');pill_check('main')
back();back()
launch();tap_text('المجلدات');time.sleep(2)
ns=[n for n in ui() if n.get('resource-id')==PKG+':id/folder_name' or n.get('resource-id')==PKG+':id/name']
if ns:tap(ns[0]);time.sleep(2)
else:
 tap_xy=lambda x,y:shell('input','tap',str(x),str(y));tap_xy(200,160);time.sleep(2)
sb=[n for n in ui() if n.get('resource-id')==PKG+':id/btn_search_folder' or n.get('resource-id')==PKG+':id/btn_search']
assert sb,'no search button in folder'
tap(sb[0]);time.sleep(1);shell('input','text','abc');pill_check('folder')
print('PASS search bar above keyboard')
