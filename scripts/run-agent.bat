@echo off
rem Starts a LogicLens agent that tails one log file.
rem Usage: scripts\run-agent.bat <serverHost> <port> <agentName> <logFilePath> [--from-start] [--no-color]
setlocal
cd /d "%~dp0.."
set "JAVA=java"
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JAVA=%JAVA_HOME%\bin\java.exe"
if not exist out\logiclens call scripts\build.bat || exit /b 1
rem UTF-8 console code page so the alert emoji can be shown (falls back to [!] otherwise)
chcp 65001 >nul
if "%~4"=="" (
  echo Usage: scripts\run-agent.bat ^<serverHost^> ^<port^> ^<agentName^> ^<logFilePath^> [--from-start] [--no-color]
  echo Example: scripts\run-agent.bat localhost 5050 web-server-1 sample\web.log
  exit /b 2
)
"%JAVA%" -cp out logiclens.agent.LogAgent %*
