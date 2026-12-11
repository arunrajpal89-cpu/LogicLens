@echo off
rem Compiles all LogicLens sources into .\out using plain javac (Java 17+).
setlocal EnableDelayedExpansion
cd /d "%~dp0.."
set "JAVAC=javac"
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\javac.exe" set "JAVAC=%JAVA_HOME%\bin\javac.exe"
if exist out rmdir /s /q out
mkdir out
if not exist logs mkdir logs
if not exist sample mkdir sample
rem Build an argument file; forward slashes + quotes keep paths with spaces safe.
for /r src %%f in (*.java) do (
  set "p=%%f"
  set "p=!p:\=/!"
  echo "!p!">>out\sources.txt
)
"%JAVAC%" -encoding UTF-8 --release 17 -Xlint:all -d out @out\sources.txt
if errorlevel 1 (
  echo Build FAILED
  exit /b 1
)
del out\sources.txt
echo Build OK -^> out\
