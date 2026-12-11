@echo off
rem Starts the fake log generator.
rem Usage: scripts\run-generator.bat <outputFile> <web|db|payment> [linesPerSecond] [errorRatePercent]
setlocal
cd /d "%~dp0.."
set "JAVA=java"
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JAVA=%JAVA_HOME%\bin\java.exe"
if not exist out\logiclens call scripts\build.bat || exit /b 1
rem UTF-8 console code page so the alert emoji can be shown (falls back to [!] otherwise)
chcp 65001 >nul
if "%~2"=="" (
  echo Usage: scripts\run-generator.bat ^<outputFile^> ^<web^|db^|payment^> [linesPerSecond] [errorRatePercent]
  echo Example: scripts\run-generator.bat sample\web.log web 2 2
  exit /b 2
)
"%JAVA%" -cp out logiclens.tools.LogGenerator %*
