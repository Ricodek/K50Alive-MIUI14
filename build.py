import os,pathlib,subprocess,zipfile,shutil,secrets,sys
P=pathlib.Path
os.chdir(P(__file__).resolve().parent)
sdk_env=os.getenv('ANDROID_HOME') or os.getenv('ANDROID_SDK_ROOT')
if not sdk_env: raise SystemExit('请先设置 ANDROID_HOME 环境变量指向 Android SDK 目录')
sdk=P(sdk_env)
bt=sdk/'build-tools/36.1.0'
jar=sdk/'platforms/android-34/android.jar'
def run(*a):subprocess.run(list(map(str,a)),check=True)
k=P('../keys');k.mkdir(exist_ok=True)
ks=k/'local.p12';pw=k/'pass'
if not ks.exists():
 pw.write_text(secrets.token_hex(24))
 run('keytool','-genkeypair','-keystore',ks,'-alias','k50','-storepass:file',pw,'-keyalg','RSA','-validity','10000','-dname','CN=K50Alive')
args=sys.argv[1:]
if '--check' in args:
 targets=['check']
elif 'preview' in args:
 targets=['preview']
else:
 targets=['preview','module']
mod_only={'Hooks','Config','StateSync','QihangWallpaperService'}
for target in targets:
 mod=(target=='module')
 check=(target=='check')
 name='Check' if check else ('Module' if mod else 'Preview')
 pkg='dev.ricodek.k50alive'+('' if mod else '.preview')
 b=P('build')/name
 if b.exists():shutil.rmtree(b)
 for x in ['classes','stub','dex']:(b/x).mkdir(parents=True,exist_ok=True)
 shutil.copytree('assets',b/'assets',dirs_exist_ok=True)
 if mod:(b/'assets/xposed_init').write_text('dev.ricodek.k50alive.Hooks\n')
 perms="""<uses-feature android:name="android.software.live_wallpaper" android:required="false"/>
 <uses-permission android:name="android.permission.SET_WALLPAPER"/>
 <uses-permission android:name="android.permission.WAKE_LOCK"/>
 <uses-permission android:name="android.permission.AMBIENT_WALLPAPER"/>""" if mod else ''
 meta="""<meta-data android:name="xposedmodule" android:value="true"/>
 <meta-data android:name="xposedminversion" android:value="93"/>
 <meta-data android:name="xposedscope" android:resource="@array/xposed_scope"/>
 <meta-data android:name="xposeddescription" android:value="勾选系统框架、系统界面、小米息屏显示，K50 Ultra MIUI 14.0.5.0 单Surface一体化联动"/>
 <service android:name="dev.ricodek.k50alive.QihangWallpaperService" android:exported="true" android:directBootAware="true" android:label="@string/wp_name" android:permission="android.permission.BIND_WALLPAPER">
  <intent-filter><action android:name="android.service.wallpaper.WallpaperService"/></intent-filter>
  <meta-data android:name="android.service.wallpaper" android:resource="@xml/k50_wallpaper"/>
 </service>
 <provider android:name="dev.ricodek.k50alive.Config" android:authorities="dev.ricodek.k50alive.config" android:exported="true" android:directBootAware="true"/>""" if mod else ''
 inst=f'<instrumentation android:name="dev.ricodek.k50alive.Check" android:targetPackage="{pkg}"/>' if check else ''
 app_attrs='android:directBootAware="true" ' if mod else ''
 (b/'AndroidManifest.xml').write_text(f"""<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="{pkg}" android:versionCode="33" android:versionName="3.3">
 <uses-sdk android:minSdkVersion="33" android:targetSdkVersion="33"/>
 {perms}
 <application {app_attrs}android:allowBackup="false" android:label="启航 · {'联动' if mod else '预览'}" android:hardwareAccelerated="true" android:theme="@android:style/Theme.Material.NoActionBar">
 {meta}<activity android:name="dev.ricodek.k50alive.Main" android:screenOrientation="portrait" android:exported="true">
 <intent-filter><action android:name="android.intent.action.MAIN"/><category android:name="android.intent.category.LAUNCHER"/></intent-filter></activity></application>{inst}</manifest>""",encoding='utf8')
 aapt_cmd=[bt/'aapt.exe','package','-f','-M',b/'AndroidManifest.xml','-A',b/'assets','-I',jar,'-F',b/'base.apk']
 if mod:aapt_cmd+=['-S','res']
 run(*aapt_cmd)
 def javac(dest,src):run('javac','-encoding','UTF-8','-Xlint:-options','--release','8','-cp',str(jar)+os.pathsep+str(b/'stub'),'-d',b/dest,*src)
 if mod:javac('stub',P('stub').rglob('*.java'))
 srcs=[x for x in P('src').glob('*.java') if mod or x.stem not in mod_only]
 if check:srcs+=list(P('check').glob('*.java'))
 javac('classes',srcs)
 run(bt/'d8.bat','--min-api','33','--lib',jar,'--classpath',b/'stub','--output',b/'dex',*(b/'classes').rglob('*.class'))
 with zipfile.ZipFile(b/'base.apk','a') as z:z.write(b/'dex/classes.dex','classes.dex')
 run(bt/'zipalign.exe','-f','4',b/'base.apk',b/'aligned.apk')
 out=P('build')/('K50Alive-'+name+'.apk')
 run(bt/'apksigner.bat','sign','--ks',ks,'--ks-pass','file:'+str(pw),'--out',out,b/'aligned.apk')
 run(bt/'apksigner.bat','verify',out)
