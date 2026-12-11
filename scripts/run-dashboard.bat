@echo off
rem Starts the LogicLens graphical dashboard (defaults: localhost 5050).
rem Usage: scripts\run-dashboard.bat [serverHost] [port] [name]
setlocal
cd /d "%~dp0.."
set "JAVA=java"
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JAVA=%JAVA_HOME%\bin\java.exe"
if not exist out\logiclens call scripts\build.bat || exit /b 1
"%JAVA%" -cp out logiclens.dashboard.LogDashboard %*
