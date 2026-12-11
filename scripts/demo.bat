@echo off
rem LogicLens full demo for Windows: opens one console window per component.
rem   1 server + 3 generators (web, db, payment) + 3 agents + 1 viewer.
rem Type a number + Enter in the "Generator db" window to change its error rate.
rem Usage: scripts\demo.bat [port]
setlocal
cd /d "%~dp0.."
set "PORT=%~1"
if "%PORT%"=="" set "PORT=5050"
if not exist out\logiclens call scripts\build.bat || exit /b 1
if not exist sample mkdir sample
del /q sample\*.log 2>nul

start "LogicLens Server" cmd /k scripts\run-server.bat %PORT%
timeout /t 2 /nobreak >nul
start "Generator web" cmd /k scripts\run-generator.bat sample\web.log web 2 2
start "Generator db" cmd /k scripts\run-generator.bat sample\db.log db 2 2
start "Generator payment" cmd /k scripts\run-generator.bat sample\payment.log payment 2 2
timeout /t 1 /nobreak >nul
start "Agent web-server-1" cmd /k scripts\run-agent.bat localhost %PORT% web-server-1 sample\web.log
start "Agent db-server" cmd /k scripts\run-agent.bat localhost %PORT% db-server sample\db.log
start "Agent payment-app" cmd /k scripts\run-agent.bat localhost %PORT% payment-app sample\payment.log
timeout /t 1 /nobreak >nul
start "LogicLens Viewer" cmd /k scripts\run-viewer.bat localhost %PORT%

echo.
echo LogicLens demo started on port %PORT% (8 windows).
echo  - In the Viewer window try: agents, live, filter ERROR, filter ALL, search timeout, stats, alerts
echo  - In the "Generator db" window type 60 + Enter  -^> HIGH error-rate alert
echo  - Close the "Agent payment-app" window -^> CRITICAL offline alert; run it again -^> back online
echo  - Ctrl+C in the server window, then scripts\run-server.bat %PORT% -^> agents reconnect, nothing lost
