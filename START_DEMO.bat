@echo off
rem ============================================================================
rem  LogicLens - one-click demo launcher (Windows)
rem
rem  Double-click this file. It will:
rem    1. find Java (JAVA_HOME, the JDK on this PC, or java on the PATH)
rem    2. compile the project
rem    3. pick a free port (5050, or the next free one)
rem    4. open the Demo Control Panel and start the whole demo automatically:
rem       server + 3 applications + 3 agents + dashboard window
rem  Then just use the scenario buttons in the Control Panel.
rem  Close the Control Panel (or press "Stop all") to stop everything.
rem ============================================================================
setlocal
title LogicLens Demo Launcher
cd /d "%~dp0"

echo.
echo  ==============================================
echo    LogicLens - starting the demo
echo  ==============================================
echo.

rem ---- 1. Find Java -----------------------------------------------------------
set "DEFAULT_JDK=D:\download\EXTRA DOWNLOADS\openjdk-24.0.1_windows-x64_bin\jdk-24.0.1"
if defined JAVA_HOME if not exist "%JAVA_HOME%\bin\javac.exe" set "JAVA_HOME="
if not defined JAVA_HOME if exist "%DEFAULT_JDK%\bin\javac.exe" set "JAVA_HOME=%DEFAULT_JDK%"

if defined JAVA_HOME goto :have_java_home
where javac >nul 2>nul
if errorlevel 1 goto :no_java
set "JAVAW=javaw"
echo  [1/4] Java found on the PATH
goto :java_ok
:have_java_home
set "JAVAW=%JAVA_HOME%\bin\javaw.exe"
echo  [1/4] Java found: "%JAVA_HOME%"
:java_ok

rem ---- 2. Compile ---------------------------------------------------------------
echo  [2/4] Compiling LogicLens...
call scripts\build.bat >"%TEMP%\logiclens-build.txt" 2>&1
if errorlevel 1 (
  type "%TEMP%\logiclens-build.txt"
  echo.
  echo  ERROR: compilation failed - see the messages above.
  pause
  exit /b 1
)
echo        Build OK

rem ---- 3. Pick a free port ------------------------------------------------------
set "PORT="
for %%P in (5050 5051 5052 5053 5054 5055) do (
  if not defined PORT (
    netstat -ano | findstr /r /c:":%%P .*LISTENING" >nul || set "PORT=%%P"
  )
)
if not defined PORT (
  echo  ERROR: ports 5050-5055 are all in use. Close other LogicLens windows and try again.
  pause
  exit /b 1
)
echo  [3/4] Using port %PORT%

rem ---- 4. Launch ----------------------------------------------------------------
echo  [4/4] Opening the Demo Control Panel - the demo starts by itself.
echo        The Dashboard window opens a few seconds later.
start "LogicLens" "%JAVAW%" -cp out logiclens.demo.DemoControlPanel %PORT% --autostart

echo.
echo  Done. In the Control Panel use the scenario buttons:
echo    Database failure, Out of memory, Crash / Restart payment agent,
echo    Restart central server, Back to normal.
echo  Close the Control Panel to stop everything.
echo.
echo  (This window closes in 10 seconds.)
timeout /t 10 >nul
endlocal
exit /b 0

:no_java
echo  [1/4] ERROR: Java was not found.
echo        Install JDK 17 or newer, or edit DEFAULT_JDK at the top of this file.
echo.
pause
exit /b 1
