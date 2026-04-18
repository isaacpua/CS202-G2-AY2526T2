@echo off
setlocal EnableExtensions EnableDelayedExpansion

set "SCRIPT_DIR=%~dp0"
set "TIME_LIMIT=29.5"
set "THREADS="
set "INSTANCE="
set "BB_OUTPUT=results\single_mns.txt"
set "GENETIC_OUTPUT=results\single_genetic.txt"
set "GRPW_OUTPUT=results\single_grpw.txt"
set "SOLVER=all"

:parse_args
if "%~1"=="" goto args_done

if defined SOLVER_CONT (
  set "NEXT_TOKEN=%~1"
  if not "!NEXT_TOKEN:~0,1!"=="-" (
    set "SOLVER=!SOLVER!,%~1"
    shift
    goto parse_args
  )
  set "SOLVER_CONT="
)

if /i "%~1"=="--instance" (
  if "%~2"=="" goto missing_value
  set "INSTANCE=%~f2"
  shift
  shift
  goto parse_args
)
if /i "%~1"=="-i" (
  if "%~2"=="" goto missing_value
  set "INSTANCE=%~f2"
  shift
  shift
  goto parse_args
)
if /i "%~1"=="--time-limit" (
  if "%~2"=="" goto missing_value
  set "TIME_LIMIT=%~2"
  shift
  shift
  goto parse_args
)
if /i "%~1"=="-t" (
  if "%~2"=="" goto missing_value
  set "TIME_LIMIT=%~2"
  shift
  shift
  goto parse_args
)
if /i "%~1"=="--threads" (
  if "%~2"=="" goto missing_value
  set "THREADS=%~2"
  shift
  shift
  goto parse_args
)
if /i "%~1"=="--solver" (
  if "%~2"=="" goto missing_value
  set "SOLVER=%~2"
  set "SOLVER_CONT=1"
  shift
  shift
  goto parse_args
)
if /i "%~1"=="--help" goto usage_ok
if /i "%~1"=="-h" goto usage_ok

if not defined INSTANCE (
  set "INSTANCE=%~f1"
  shift
  goto parse_args
)

echo Unknown argument: %~1 1>&2
goto usage_err

:missing_value
echo Missing value for %~1 1>&2
goto usage_err

:usage_ok
echo Usage: %~nx0 --instance path\to\file.SCH [--time-limit seconds] [--threads n] [--solver all^|mns^|genetic^|grpw^|mns,genetic]
echo        %~nx0 path\to\file.SCH [--time-limit seconds] [--threads n] [--solver all^|mns^|genetic^|grpw^|mns,genetic]
exit /b 0

:usage_err
echo Usage: %~nx0 --instance path\to\file.SCH [--time-limit seconds] [--threads n] [--solver all^|mns^|genetic^|grpw^|mns,genetic] 1>&2
echo        %~nx0 path\to\file.SCH [--time-limit seconds] [--threads n] [--solver all^|mns^|genetic^|grpw^|mns,genetic] 1>&2
exit /b 1

:args_done
if not defined INSTANCE goto usage_err
call :resolve_solver || goto usage_err

if not exist "%INSTANCE%" (
  echo Instance file not found: %INSTANCE% 1>&2
  exit /b 1
)

pushd "%SCRIPT_DIR%\.." >nul
if errorlevel 1 (
  echo Failed to change to repository root. 1>&2
  exit /b 1
)

if not exist "results" mkdir "results"

set "THREAD_ARGS="
if defined THREADS set "THREAD_ARGS=--threads %THREADS%"

if "%RUN_BB%"=="1" call :compile_bb || goto failed
if "%RUN_GENETIC%"=="1" call :compile_genetic || goto failed
if "%RUN_GRPW%"=="1" call :compile_grpw || goto failed

if "%RUN_BB%"=="1" call :run_bb || goto failed
if "%RUN_GENETIC%"=="1" call :run_genetic || goto failed
if "%RUN_GRPW%"=="1" call :run_grpw || goto failed

echo Done.
if "%RUN_BB%"=="1" echo   %BB_OUTPUT%
if "%RUN_GENETIC%"=="1" echo   %GENETIC_OUTPUT%
if "%RUN_GRPW%"=="1" echo   %GRPW_OUTPUT%
popd >nul
exit /b 0

:failed
set "EXIT_CODE=%ERRORLEVEL%"
popd >nul
exit /b %EXIT_CODE%

:resolve_solver
set "RUN_BB=0"
set "RUN_GENETIC=0"
set "RUN_GRPW=0"
set "SOLVER=%SOLVER: =%"

if "%SOLVER%"=="" (
  echo Missing value for --solver 1>&2
  exit /b 1
)

if /i "%SOLVER%"=="all" (
  set "RUN_BB=1"
  set "RUN_GENETIC=1"
  set "RUN_GRPW=1"
  exit /b 0
)

set "HAS_ANY="
for %%S in (%SOLVER:,= %) do (
  set "TOK=%%~S"
  if /i "!TOK!"=="gprw" set "TOK=grpw"

  if /i "!TOK!"=="mns" (
    set "RUN_BB=1"
    set "HAS_ANY=1"
  ) else if /i "!TOK!"=="genetic" (
    set "RUN_GENETIC=1"
    set "HAS_ANY=1"
  ) else if /i "!TOK!"=="grpw" (
    set "RUN_GRPW=1"
    set "HAS_ANY=1"
  ) else (
    echo Invalid value for --solver: %%~S 1>&2
    exit /b 1
  )
)

if not defined HAS_ANY (
  echo Invalid value for --solver: %SOLVER% 1>&2
  exit /b 1
)

exit /b 0

:compile_bb
echo [MNS] Compiling
if not exist "MNS\out" mkdir "MNS\out"
javac -d "MNS\out" ^
  MNS\src\MNS\Solver.java ^
  model\src\rcpsp\model\Activity.java ^
  model\src\rcpsp\model\RCPSPInstance.java ^
  model\src\rcpsp\io\SchParser.java
if errorlevel 1 exit /b %ERRORLEVEL%
exit /b 0

:compile_genetic
echo [genetic] Compiling
if not exist "genetic\out" mkdir "genetic\out"
javac -d "genetic\out" ^
  genetic\src\genetic\GeneticSolver.java ^
  genetic\src\genetic\Main.java ^
  model\src\rcpsp\model\Activity.java ^
  model\src\rcpsp\model\RCPSPInstance.java ^
  model\src\rcpsp\model\Schedule.java ^
  model\src\rcpsp\io\SchParser.java
if errorlevel 1 exit /b %ERRORLEVEL%
exit /b 0

:compile_grpw
echo [GRPW] Compiling
if not exist "GRPW\out" mkdir "GRPW\out"
javac -d "GRPW\out" ^
  GRPW\src\grpw\Solver.java ^
  GRPW\src\grpw\Main.java ^
  model\src\rcpsp\model\Activity.java ^
  model\src\rcpsp\model\RCPSPInstance.java ^
  model\src\rcpsp\model\Schedule.java ^
  model\src\rcpsp\io\SchParser.java
if errorlevel 1 exit /b %ERRORLEVEL%
exit /b 0

:run_bb
echo [MNS] Solving %INSTANCE%
set "BB_LINE="
for /f "usebackq delims=" %%L in (`java -cp "MNS\out" MNS.Solver "%INSTANCE%" "%TIME_LIMIT%"`) do (
  set "BB_LINE=%%L"
)
if errorlevel 1 exit /b %ERRORLEVEL%
set "BB_LINE=!BB_LINE:,= !"
> "%BB_OUTPUT%" echo(!BB_LINE!
echo !BB_LINE!
if errorlevel 1 exit /b %ERRORLEVEL%
exit /b 0

:run_genetic
echo [genetic] Solving %INSTANCE%
java -cp "genetic\out" genetic.Main --instance "%INSTANCE%" --time-limit "%TIME_LIMIT%" > "%GENETIC_OUTPUT%"
if errorlevel 1 exit /b %ERRORLEVEL%
type "%GENETIC_OUTPUT%"
exit /b 0

:run_grpw
echo [GRPW] Solving %INSTANCE%
java -cp "GRPW\out" grpw.Main --instance "%INSTANCE%" --time-limit "%TIME_LIMIT%" > "%GRPW_OUTPUT%"
if errorlevel 1 exit /b %ERRORLEVEL%
type "%GRPW_OUTPUT%"
exit /b 0
