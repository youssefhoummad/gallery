import subprocess,time,os,xml.etree.ElementTree as ET,struct,zlib
PKG='com.temzit.gallery'
def adb(*args):return subprocess.check_output(['adb',*args],text=True).strip()
def shell(*args):return adb('shell',*args)
def ui():
 shell('uiautomator','dump','/sdcard/window.xml')
 return ET.fromstring(adb('exec-out','cat','/sdcard/window.xml'))
def tap_text(label):
 nodes=[n for n in ui().iter('node') if n.get('text')==label]
 assert nodes,'Missing label '+label
 import re
 x1,y1,x2,y2=map(int,re.findall(r'\d+',nodes[0].get('bounds')))
 shell('input','tap',str((x1+x2)//2),str((y1+y2)//2));time.sleep(1)
def check_toolbar_insets():
 import re
 for n in ui().iter('node'):
  if n.get('resource-id')==PKG+':id/btn_more':
   y=int(re.findall(r'\d+',n.get('bounds'))[1]);assert y>=24,('toolbar overlaps status bar',y)
def shot(name):
 os.makedirs('screenshots',exist_ok=True)
 with open('screenshots/'+name+'.png','wb') as f:subprocess.run(['adb','exec-out','screencap','-p'],stdout=f,check=True)
def launch():
 shell('input','keyevent','4');shell('input','keyevent','3')
 shell('am','start','-W','-n',PKG+'/.ui.main.MainActivity');time.sleep(3)
mode=os.environ['DEVICE_MODE']
shell('wm','density','160');shell('wm','size','800x1280' if mode=='tablet' else '393x851')
# Let SystemUI settle after applying test display geometry.
time.sleep(3)
shell('input','keyevent','4');shell('input','keyevent','3')
adb('install','-r','app.apk')
for lang in ['en','ar']:
 shell('pm','clear',PKG)
 shell('cmd','locale','set-app-locales',PKG,'--user','0','--locales',lang)
 launch()
 for page in range(3):
  shot(f'{mode}-{lang}-intro-{page}')
  tap_text(('Next' if lang=='en' else 'التالي') if page<2 else ('Get started' if lang=='en' else 'ابدأ'))
 shot(f'{mode}-{lang}-permission')
 assert any(n.get('text')==('Grant permission' if lang=='en' else 'منح الإذن') for n in ui().iter('node'))
 shell('pm','grant',PKG,'android.permission.READ_MEDIA_IMAGES');shell('pm','grant',PKG,'android.permission.READ_MEDIA_VIDEO')
 # Generate colored media fixtures without external dependencies.
 for i in range(12):
  def chunk(t,d):return struct.pack('>I',len(d))+t+d+struct.pack('>I',zlib.crc32(t+d)&0xffffffff)
  row=bytes([0])+bytes([(i*37)%256,(i*61)%256,(i*83)%256])*160
  png=b'\x89PNG\r\n\x1a\n'+chunk(b'IHDR',struct.pack('>IIBBBBB',160,160,8,2,0,0,0))+chunk(b'IDAT',zlib.compress(row*160))+chunk(b'IEND',b'')
  open('/tmp/fixture.png','wb').write(png)
  remote=f'/sdcard/DCIM/Gallery-test-{i}.png';adb('push','/tmp/fixture.png',remote)
  shell('am','broadcast','-a','android.intent.action.MEDIA_SCANNER_SCAN_FILE','-d','file://'+remote)
 shell('am','force-stop',PKG);launch();time.sleep(3)
 check_toolbar_insets()
 if mode == 'phone':
  import re
  ns=list(ui().iter('node'))
  search=next(n for n in ns if n.get('resource-id')==PKG+':id/btn_search_main')
  bounds=list(map(int,re.findall(r'\d+',search.get('bounds'))))
  assert (bounds[0]+bounds[2])/2 > 300 if lang=='en' else (bounds[0]+bounds[2])/2 < 90
  icon=next(n for n in ns if n.get('resource-id')==PKG+':id/tab_icon' and n.get('bounds')!='[0,0][0,0]')
  label=next(n for n in ns if n.get('resource-id')==PKG+':id/tab_label' and n.get('text')==('Photos' if lang=='en' else 'الصور'))
  ib=list(map(int,re.findall(r'\d+',icon.get('bounds'))));lb=list(map(int,re.findall(r'\d+',label.get('bounds'))))
  # Selected-tab icon: left of the label in English, right of it in Arabic.
  assert (ib[2]<=lb[0]+2) if lang=='en' else (ib[0]>=lb[2]-2),('tab icon side',lang,ib,lb)
 shot(f'{mode}-{lang}-gallery')
 assert any(n.get('text')==('Photos' if lang=='en' else 'الصور') for n in ui().iter('node'))
 if mode=='tablet':
  shell('wm','size','1280x800');time.sleep(3);shot(f'{mode}-{lang}-landscape')
  shell('wm','size','800x1280');time.sleep(2)
 # Warm launch must not show intro again.
 shell('am','force-stop',PKG);launch()
 assert not any(n.get('text')==('Skip' if lang=='en' else 'تخطي') for n in ui().iter('node'))
print('PASS',mode,'English/Arabic intro, permission, gallery and warm launch')

# Explicit light/dark system-bar regression screenshots on the main screen.
for theme in ['yes','no']:
 if mode=='phone' and theme=='yes':
  shell('cmd','locale','set-app-locales',PKG,'--user','0','--locales','en');shell('cmd','uimode','night','yes');shell('am','force-stop',PKG);launch();time.sleep(2);shot('phone-en-night-yes');shell('cmd','locale','set-app-locales',PKG,'--user','0','--locales','ar')
 shell('cmd','uimode','night',theme)
 shell('am','force-stop',PKG);launch();time.sleep(2)
 shot(f'{mode}-ar-night-{theme}')
 with open('screenshots/'+mode+'-night-'+theme+'-window.txt','w') as f:f.write(shell('dumpsys','window',PKG))
