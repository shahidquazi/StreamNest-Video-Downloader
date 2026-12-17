@echo off
setlocal EnableExtensions DisableDelayedExpansion
cd /d "%~dp0"
set "ROOT=%~dp0"
set "LOG=%ROOT%StreamNest-build.log"
set "JDKDIR=%LOCALAPPDATA%\StreamNestBuild\jdk17"
>"%LOG%" echo StreamNest V2 build started %DATE% %TIME%
if not exist "%ROOT%gradlew.bat" (
 echo Place this BAT in the extracted StreamNest project folder.
 goto fail
)
echo [1/4] Checking Java 17...
set "JAVA_HOME="
for /d %%D in ("%JDKDIR%\jdk-17*") do if exist "%%~fD\bin\javac.exe" set "JAVA_HOME=%%~fD"
if not defined JAVA_HOME (
 echo Downloading Eclipse Temurin JDK 17 for Windows x64...
 powershell -NoProfile -Command "$ErrorActionPreference='Stop'; $d=$env:JDKDIR; New-Item -ItemType Directory -Force -Path $d | Out-Null; $z=Join-Path $d 'jdk17.zip'; curl.exe -fL --retry 2 --progress-bar 'https://api.adoptium.net/v3/binary/latest/17/ga/windows/x64/jdk/hotspot/normal/eclipse' -o $z; if($LASTEXITCODE -ne 0){throw 'JDK download failed'}; Write-Host 'Extracting Java 17...'; Expand-Archive -LiteralPath $z -DestinationPath $d -Force; Remove-Item -LiteralPath $z"
 if errorlevel 1 goto fail
)
for /d %%D in ("%JDKDIR%\jdk-17*") do if exist "%%~fD\bin\javac.exe" set "JAVA_HOME=%%~fD"
if not defined JAVA_HOME goto fail
set "PATH=%JAVA_HOME%\bin;%PATH%"
java -version
java -version >>"%LOG%" 2>&1
if errorlevel 1 goto fail
echo [2/4] Checking Android SDK...
if not defined ANDROID_HOME if defined ANDROID_SDK_ROOT set "ANDROID_HOME=%ANDROID_SDK_ROOT%"
if not defined ANDROID_HOME set "ANDROID_HOME=%LOCALAPPDATA%\Android\Sdk"
if not exist "%ANDROID_HOME%\platforms\android-35\android.jar" (
 echo Android SDK 35 missing. Install Android 15 API 35 in SDK Manager.
 >>"%LOG%" echo Android SDK 35 missing.
 goto fail
)
set "ANDROID_SDK_ROOT=%ANDROID_HOME%"
set "SDK_ESC=%ANDROID_HOME:\=/%"
>"%ROOT%local.properties" echo sdk.dir=%SDK_ESC%
>>"%LOG%" echo SDK: %ANDROID_HOME%
echo [3/4] Building APK. Live progress follows...
powershell -NoProfile -Command "& cmd.exe /d /c 'gradlew.bat :app:assembleDebug --no-daemon --console=plain --stacktrace' 2>&1 | ForEach-Object { $line=$_.ToString(); Write-Host $line; Add-Content -LiteralPath $env:LOG -Value $line -Encoding UTF8 }; exit $LASTEXITCODE"
if errorlevel 1 goto fail
echo [4/4] Copying APK...
set "APK="
for %%F in ("%ROOT%app\build\outputs\apk\debug\*arm64-v8a*.apk") do if exist "%%~fF" set "APK=%%~fF"
if not defined APK goto fail
if not exist "%ROOT%APK" mkdir "%ROOT%APK"
copy /y "%APK%" "%ROOT%APK\StreamNest-1.7-arm64-v8a.apk" >>"%LOG%" 2>&1
if errorlevel 1 goto fail
echo SUCCESS: APK\StreamNest-1.7-arm64-v8a.apk
explorer "%ROOT%APK"
pause
exit /b 0
:fail
echo Build not completed. Send StreamNest-build.log or screenshot to ChatGPT.
pause
exit /b 1
