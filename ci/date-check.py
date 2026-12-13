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
def tap_id(rid):
 ns=[n for n in ui() if n.get('resource-id')==rid or n.get('resource-id')==PKG+':id/'+rid];assert ns,'Missing id '+rid;tap(ns[0])
def tap_text(label):
 ns=[n for n in ui() if n.get('text')==label];assert ns,'Missing '+label;tap(ns[0])
def shot(name):
 os.makedirs('screenshots',exist_ok=True)
 with open('screenshots/'+name+'.png','wb') as f:subprocess.run(['adb','exec-out','screencap','-p'],stdout=f,check=True)
def fail(msg):
 os.makedirs('screenshots',exist_ok=True)
 open('screenshots/date-logcat.txt','w').write(adb('logcat','-d','-s','EditMedia:V','AndroidRuntime:E','MediaProvider:V','System.err:V'))
 shot('date-failure');raise SystemExit('DATE CHECK FAILED: '+msg)
from PIL import Image
Image.new('RGB',(800,600),(200,80,60)).save('/tmp/d.jpg',quality=90)
shell('wm','density','160');shell('wm','size','393x851');time.sleep(2)
adb('install','-r','app.apk')
shell('pm','clear',PKG)
for f in shell('ls','/sdcard/DCIM').split():
 shell('rm','-rf','/sdcard/DCIM/'+f);shell('am','broadcast','-a','android.intent.action.MEDIA_SCANNER_SCAN_FILE','-d','file:///sdcard/DCIM/'+f)
time.sleep(2)
adb('push','/tmp/d.jpg','/sdcard/DCIM/Datetest.jpg')
shell('am','broadcast','-a','android.intent.action.MEDIA_SCANNER_SCAN_FILE','-d','file:///sdcard/DCIM/Datetest.jpg')
shell('cmd','locale','set-app-locales',PKG,'--user','0','--locales','ar')
shell('am','start','-W','-n',PKG+'/.ui.main.MainActivity');time.sleep(3)
ns=[n for n in ui() if n.get('text')=='تخطي'];assert ns;tap(ns[0])
shell('pm','grant',PKG,'android.permission.READ_MEDIA_IMAGES');shell('pm','grant',PKG,'android.permission.READ_MEDIA_VIDEO')
time.sleep(3);shell('am','force-stop',PKG)
shell('am','start','-W','-n',PKG+'/.ui.main.MainActivity');time.sleep(4)
shell('input','tap','330','180');time.sleep(3);shot('date-1-viewer')
adb('logcat','-c')
tap_id('btn_more');time.sleep(1);tap_text('معلومات');time.sleep(1.5);tap_id('btn_edit_info');time.sleep(1);shot('date-2-edit')
before=[n.get('text') for n in ui() if n.get('resource-id')==PKG+':id/edit_date'];print('date before',before)
tap_id('edit_date');time.sleep(1.5);shot('date-3-picker')
if not [n for n in ui() if n.get('resource-id')=='android:id/button1']:fail('date picker did not open (crash?)')
txt=''.join((n.get('text') or '') for n in ui());print('picker text',txt)
assert not re.search('[\u0660-\u0669\u06f0-\u06f9]',txt),'date picker shows non-Western digits'
assert re.search('[0-9]',txt),'date picker shows no digits'
shell('input','tap','162','434');time.sleep(1.5);shot('date-3b-picked')
ok=[n for n in ui() if n.get('resource-id')=='android:id/button1'];assert ok,'no OK'
tap(ok[0]);time.sleep(1.5)
after_pick=[n.get('text') for n in ui() if n.get('resource-id')==PKG+':id/edit_date'];print('date picked',after_pick)
assert after_pick!=before,'date did not change in sheet'
time_before=[n.get('text') for n in ui() if n.get('resource-id')==PKG+':id/edit_time'];print('time before',time_before)
assert time_before,'the time is not a separate tap target on the sheet'

# Batch 75: the time half of the line opens its own dialog.
tap_id('edit_time');time.sleep(1.5)
dlg=ui()
ids=[(n.get('resource-id') or '') for n in dlg]
txt=''.join((n.get('text') or '')+(n.get('content-desc') or '') for n in dlg)
print('time dialog ids',[i for i in ids if i.startswith('android:id/')])
assert any(i.endswith(('am_label','pm_label','time_header','radial_picker')) for i in ids),'time picker did not open on tapping the time'
assert not re.search('[\u0660-\u0669\u06f0-\u06f9]',txt),'time picker shows non-Western digits'
assert re.search('[0-9]',txt),'time picker shows no digits'
shot('date-3c-time')
# Flip AM/PM to whichever half is not set right now: the photo may already be PM.
was_pm=bool(time_before and 'م' in (time_before[0] or ''))
target='am_label' if was_pm else 'pm_label'
flip=[n for n in dlg if (n.get('resource-id') or '').endswith(target)]
if flip: tap(flip[0]);time.sleep(1);shot('date-3d-time-pm')
else: print('WARNING: no %s node in the time picker; the hour was not flipped'%target)
pm=flip
ok2=[n for n in ui() if n.get('resource-id')=='android:id/button1'];assert ok2,'no OK on the time picker'
tap(ok2[0]);time.sleep(1)
after_time=[n.get('text') for n in ui() if n.get('resource-id')==PKG+':id/edit_time'];print('after time',after_time)
if pm:
 expect='ص' if was_pm else 'م'
 assert after_time and expect in (after_time[0] or ''),'the AM/PM choice never reached the sheet: %s (wanted %s)'%(after_time,expect)
assert after_time and after_time[0]!=time_before[0],'the time did not change'
after_date2=[n.get('text') for n in ui() if n.get('resource-id')==PKG+':id/edit_date']
assert after_date2==after_pick,'the time dialog changed the date as well: %s vs %s'%(after_date2,after_pick)

tap_id('btn_save_info');time.sleep(2.5);shot('date-4-dialog')
print([ (n.get('resource-id'),n.get('text')) for n in ui() if 'permission' in (n.get('resource-id') or '') or 'button' in (n.get('resource-id') or '')])
allow=[n for n in ui() if (n.get('resource-id') or '').endswith(('permission_allow_button','button1')) or n.get('text') in ('Allow','السماح','السماح للتطبيق')]
if allow:tap(allow[0])
time.sleep(3);shot('date-5-after')
log=adb('logcat','-d','-s','EditMedia:V')
print('LOG',log)
os.makedirs('screenshots',exist_ok=True);open('screenshots/date-logcat.txt','w').write(log)
assert 'did not pick up' not in log,'MediaStore refused the new date/time: '+log

# Fresh read: restart the app and open the photo through search, so the value
# comes back from MediaStore and not from the app's own cache.
shell('am','force-stop',PKG)
shell('am','start','-W','-n',PKG+'/.ui.main.MainActivity');time.sleep(4)
tap_id('btn_search_main');time.sleep(1)
tap_id('search_input');shell('input','text','Datetest');time.sleep(2.5)
th=[n for n in ui() if n.get('resource-id')==PKG+':id/thumb']
assert th,'search found no photo after the restart'
tap(th[0]);time.sleep(2.5)
tap_id('btn_more');time.sleep(1);tap_text('معلومات');time.sleep(1.5)
fresh=[n.get('text') for n in ui() if n.get('resource-id')==PKG+':id/edit_date']
fresh_t=[n.get('text') for n in ui() if n.get('resource-id')==PKG+':id/edit_time']
print('date after restart',fresh,'time after restart',fresh_t)
shot('date-6-relaunch')
assert fresh and fresh[0]==after_date2[0],'the photo came back with a different date after a restart: %s vs %s'%(fresh,after_date2)
assert fresh_t and fresh_t[0]==after_time[0],'the photo came back with a different time after a restart: %s vs %s'%(fresh_t,after_time)
print('PASS date and time edit survives a restart')
