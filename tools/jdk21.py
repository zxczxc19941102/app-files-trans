from pathlib import Path
import urllib.request,zipfile
root=Path(r'E:\LanTransferToolchain');target=root/'jdk21.zip'
if not target.exists():
 url='https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.9%2B10/OpenJDK21U-jdk_x64_windows_hotspot_21.0.9_10.zip'
 print('Downloading JDK21 to fix Windows UTF8 argument-file handling',flush=True)
 with urllib.request.urlopen(url,timeout=120) as r,target.open('wb') as out:
  while chunk:=r.read(1024*1024):out.write(chunk)
if not list(root.glob('jdk-21*/bin/java.exe')):
 with zipfile.ZipFile(target) as z:z.extractall(root)
print('JDK21 ready')
