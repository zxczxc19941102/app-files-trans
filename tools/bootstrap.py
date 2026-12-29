from pathlib import Path
import urllib.request, zipfile, subprocess, os, json, traceback
ROOT=Path(r'E:\LanTransferToolchain'); ROOT.mkdir(exist_ok=True)
def get(url,name):
 p=ROOT/name
 if not p.exists():
  print('Downloading',name,flush=True)
  with urllib.request.urlopen(url,timeout=90) as r, p.with_suffix('.download').open('wb') as w:
   while b:=r.read(1024*1024):w.write(b)
  p.with_suffix('.download').replace(p)
 return p
def unzip(p,d):
 print('Extracting',p.name,flush=True)
 with zipfile.ZipFile(p) as z:z.extractall(d)
try:
 if not list(ROOT.glob('jdk*/bin/java.exe')):
  unzip(get('https://github.com/adoptium/temurin17-binaries/releases/download/jdk-17.0.17%2B10/OpenJDK17U-jdk_x64_windows_hotspot_17.0.17_10.zip','jdk17.zip'),ROOT)
 jdk=next(ROOT.glob('jdk*/bin/java.exe')).parent.parent
 sdk=ROOT/'android-sdk'; sdk.mkdir(exist_ok=True)
 if not (sdk/'cmdline-tools/latest/bin/sdkmanager.bat').exists():
  unzip(get('https://dl.google.com/android/repository/commandlinetools-win-13114758_latest.zip','commandlinetools.zip'),ROOT/'sdk-stage')
  (sdk/'cmdline-tools').mkdir(exist_ok=True)
  (ROOT/'sdk-stage/cmdline-tools').rename(sdk/'cmdline-tools/latest')
 if not (ROOT/'gradle-8.11.1/bin/gradle.bat').exists():unzip(get('https://services.gradle.org/distributions/gradle-8.11.1-bin.zip','gradle.zip'),ROOT)
 env=os.environ.copy();env['JAVA_HOME']=str(jdk);env['ANDROID_HOME']=str(sdk);env['PATH']=str(jdk/'bin')+';'+env['PATH']
 manager=str(sdk/'cmdline-tools/latest/bin/sdkmanager.bat')
 print('Accepting SDK licenses',flush=True)
 subprocess.run([manager,'--licenses'],input='y\n'*100,text=True,env=env,check=False)
 subprocess.run([manager,'platform-tools','platforms;android-35','build-tools;35.0.0','emulator','system-images;android-35;google_apis;x86_64'],env=env,check=True)
 (ROOT/'env.json').write_text(json.dumps({'java':str(jdk),'sdk':str(sdk),'gradle':str(ROOT/'gradle-8.11.1/bin/gradle.bat')}))
 print('TOOLCHAIN_READY',flush=True)
except Exception:
 traceback.print_exc();raise
