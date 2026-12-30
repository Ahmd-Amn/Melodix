@echo off
setlocal
if exist "%LOCALAPPDATA%\MelodixBuild\jdk17\bin\java.exe" set "JAVA_HOME=%LOCALAPPDATA%\MelodixBuild\jdk17"
if not defined ANDROID_HOME set "ANDROID_HOME=%LOCALAPPDATA%\Android\Sdk"
if not defined GRADLE_USER_HOME set "GRADLE_USER_HOME=%USERPROFILE%\.gradle"
call "%~dp0gradlew.bat" -p "%~dp0." :app:assembleDebug %*
exit /b %errorlevel%
