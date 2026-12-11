@echo off
rem Starts the LogicLens Demo Control Panel: one window that runs the whole demo
rem (server, 3 generators, 3 agents, dashboard) and its failure scenarios.
rem Usage: scripts\run-control-panel.bat [port]
setlocal
cd /d "%~dp0.."
set "JAVA=java"
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JAVA=%JAVA_HOME%\bin\java.exe"
if not exist out\logiclens call scripts\build.bat || exit /b 1
"%JAVA%" -cp out logiclens.demo.DemoControlPanel %*
