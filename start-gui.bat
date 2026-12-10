@echo off
setlocal
cd /d "%~dp0"
title MetroFlow Studio
if defined JAVA_HOME (
  set "METROFLOW_JAVAC=%JAVA_HOME%\bin\javac.exe"
  set "METROFLOW_JAVA=%JAVA_HOME%\bin\java.exe"
) else (
  set "METROFLOW_JAVAC=javac"
  set "METROFLOW_JAVA=java"
)
"%METROFLOW_JAVAC%" -version >nul 2>&1
if errorlevel 1 (
  echo MetroFlow needs JDK 21 or newer, including javac.
  echo Install a JDK, set JAVA_HOME or add its bin folder to PATH, then try again.
  echo See RUN_LOCALLY.md for setup instructions.
  if "%~1"=="--check" exit /b 1
  pause
  exit /b 1
)
if not exist "build\classes\metroflow\examples" mkdir "build\classes\metroflow\examples"
type nul > "build\sources.txt"
for %%F in (src\metroflow\*.java) do echo "src/metroflow/%%~nxF">> "build\sources.txt"
echo Building MetroFlow Studio...
"%METROFLOW_JAVAC%" --release 21 -encoding UTF-8 -d build\classes @build\sources.txt
if errorlevel 1 goto failed
copy /Y "web\*.html" "build\classes\metroflow\" >nul
if errorlevel 1 goto failed
copy /Y "examples\*.metro" "build\classes\metroflow\examples\" >nul
if errorlevel 1 goto failed
if "%~1"=="--check" (
  "%METROFLOW_JAVA%" -ea -cp build\classes metroflow.Main check examples/studio_example.metro
  if errorlevel 1 goto failed
  exit /b 0
)
echo Choosing an available local port for MetroFlow Studio.
echo Keep this window open. Use the browser address printed below.
"%METROFLOW_JAVA%" -ea -Xmx768m -cp build\classes metroflow.Main gui --port 0 --open
if errorlevel 1 goto failed
exit /b 0
:failed
echo.
echo MetroFlow could not start. Read the message above.
echo Copy the exact error above if you need help.
if "%~1"=="--check" exit /b 1
pause
exit /b 1
