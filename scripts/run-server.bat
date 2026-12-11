@echo off
rem Starts the LogicLens server (default port 5050).
rem Usage: scripts\run-server.bat [port] [--verbose] [--no-color]
setlocal
cd /d "%~dp0.."
set "JAVA=java"
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JAVA=%JAVA_HOME%\bin\java.exe"
if not exist out\logiclens call scripts\build.bat || exit /b 1
rem UTF-8 console code page so the alert emoji can be shown (falls back to [!] otherwise)
chcp 65001 >nul
"%JAVA%" -cp out logiclens.server.LogServer %*
