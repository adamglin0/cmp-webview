@echo off
setlocal
if "%~1"=="" (
  echo usage: build.bat ^<output-dir^>
  exit /b 1
)
set OUT=%~1\windows-x64
mkdir "%OUT%" 2>nul
if "%JAVA_HOME%"=="" (
  echo JAVA_HOME must point to a JDK
  exit /b 1
)
if "%WEBVIEW2_SDK%"=="" (
  echo WEBVIEW2_SDK is not set. Install the Microsoft.Web.WebView2 NuGet package and set WEBVIEW2_SDK to its root.
  echo Example: set WEBVIEW2_SDK=C:\packages\Microsoft.Web.WebView2.1.0.2903.40
  exit /b 1
)
cl /nologo /LD /O2 /EHsc /I"%JAVA_HOME%\include" /I"%JAVA_HOME%\include\win32" /I"%~dp0\..\include" /I"%WEBVIEW2_SDK%\build\native\include" "%~dp0\..\jni\cmp_webview_jni_common.c" "%~dp0\cmp_webview_jni_win.c" "%~dp0\cmp_webview_win.cpp" /Fe:"%OUT%\cmpwebview.dll" /link /LIBPATH:"%WEBVIEW2_SDK%\build\native\x64" WebView2Loader.dll.lib user32.lib
echo Built %OUT%\cmpwebview.dll
endlocal
