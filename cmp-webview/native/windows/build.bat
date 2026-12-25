@echo off
setlocal EnableExtensions EnableDelayedExpansion
if "%~1"=="" (
  echo usage: build.bat ^<output-dir^>
  exit /b 1
)

set "OUT=%~1\windows-x64"
mkdir "%OUT%" 2>nul

if "%JAVA_HOME%"=="" (
  echo JAVA_HOME must point to a JDK
  exit /b 1
)

where cl >nul 2>nul
if errorlevel 1 (
  set "VSWHERE=%ProgramFiles(x86)%\Microsoft Visual Studio\Installer\vswhere.exe"
  if exist "!VSWHERE!" (
    for /f "usebackq tokens=*" %%i in (`"!VSWHERE!" -latest -products * -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath`) do (
      set "VSINSTALL=%%i"
    )
  )
  if defined VSINSTALL if exist "!VSINSTALL!\VC\Auxiliary\Build\vcvars64.bat" (
    call "!VSINSTALL!\VC\Auxiliary\Build\vcvars64.bat" >nul
  )
)

where cl >nul 2>nul
if errorlevel 1 (
  echo MSVC cl.exe was not found. Open an x64 Native Tools prompt or install Visual Studio C++ tools.
  exit /b 1
)

if "%WEBVIEW2_SDK%"=="" (
  set "WEBVIEW2_VERSION=1.0.4402.50"
  set "WEBVIEW2_ROOT=%~dp0..\..\build\webview2-sdk"
  set "WEBVIEW2_SDK=!WEBVIEW2_ROOT!\Microsoft.Web.WebView2.!WEBVIEW2_VERSION!"
  if not exist "!WEBVIEW2_SDK!\build\native\include\WebView2.h" (
    echo Downloading Microsoft.Web.WebView2 !WEBVIEW2_VERSION! ...
    mkdir "!WEBVIEW2_ROOT!" 2>nul
    set "NUPKG=!WEBVIEW2_ROOT!\webview2.nupkg"
    curl -fsSL -o "!NUPKG!" "https://www.nuget.org/api/v2/package/Microsoft.Web.WebView2/!WEBVIEW2_VERSION!"
    if errorlevel 1 (
      echo Failed to download the WebView2 NuGet package.
      exit /b 1
    )
    mkdir "!WEBVIEW2_SDK!" 2>nul
    rem NuGet packages are zip archives. Prefer unzip, then Windows tar, then PowerShell.
    unzip -qo "!NUPKG!" -d "!WEBVIEW2_SDK!" 2>nul
    if errorlevel 1 tar -xf "!NUPKG!" -C "!WEBVIEW2_SDK!"
    if errorlevel 1 powershell -NoProfile -Command "Copy-Item -Force '!NUPKG!' '!NUPKG!.zip'; Expand-Archive -Force '!NUPKG!.zip' '!WEBVIEW2_SDK!'"
    if not exist "!WEBVIEW2_SDK!\build\native\include\WebView2.h" (
      echo Failed to extract the WebView2 NuGet package.
      exit /b 1
    )
  )
)

if not exist "%WEBVIEW2_SDK%\build\native\include\WebView2.h" (
  echo WebView2 headers not found under WEBVIEW2_SDK=%WEBVIEW2_SDK%
  exit /b 1
)

set "LOADER_LIB=WebView2LoaderStatic.lib"
if not exist "%WEBVIEW2_SDK%\build\native\x64\WebView2LoaderStatic.lib" (
  echo WebView2LoaderStatic.lib not found; falling back to WebView2Loader.dll.lib
  set "LOADER_LIB=WebView2Loader.dll.lib"
)

cl /nologo /LD /O2 /EHsc /std:c++17 /utf-8 ^
  /I"%JAVA_HOME%\include" /I"%JAVA_HOME%\include\win32" /I"%~dp0\..\include" ^
  /I"%WEBVIEW2_SDK%\build\native\include" ^
  "%~dp0\..\jni\cmp_webview_jni_common.c" ^
  "%~dp0\cmp_webview_jni_win.c" ^
  "%~dp0\cmp_webview_win.cpp" ^
  /Fe:"%OUT%\cmpwebview.dll" ^
  /link /LIBPATH:"%WEBVIEW2_SDK%\build\native\x64" !LOADER_LIB! version.lib ole32.lib oleaut32.lib user32.lib gdi32.lib advapi32.lib
if errorlevel 1 exit /b 1

if /I "!LOADER_LIB!"=="WebView2Loader.dll.lib" (
  copy /Y "%WEBVIEW2_SDK%\build\native\x64\WebView2Loader.dll" "%OUT%\WebView2Loader.dll" >nul
)

echo Built %OUT%\cmpwebview.dll
endlocal
