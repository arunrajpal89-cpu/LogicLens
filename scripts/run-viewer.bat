@echo off
rem Starts the LogicLens admin viewer (defaults: localhost 5050).
rem Usage: scripts\run-viewer.bat [serverHost] [port] [viewerName] [--no-color]
setlocal
cd /d "%~dp0.."
set "JAVA=java"
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JAVA=%JAVA_HOME%\bin\java.exe"
if not exist out\logiclens call scripts\build.bat || exit /b 1
rem UTF-8 console code page so the alert emoji can be shown (falls back to [!] otherwise)
chcp 65001 >nul
if "%~2"=="" (
  "%JAVA%" -cp out logiclens.viewer.LogViewer localhost 5050 %*
) else (
  "%JAVA%" -cp out logiclens.viewer.LogViewer %*
)
