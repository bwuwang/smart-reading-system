@echo off
REM ============================================================
REM Smart Reading System Startup Script
REM ============================================================
setlocal enabledelayedexpansion

REM ===== Configuration =====
set ROOT=%~dp0
set MAVEN_CMD=D:\maven-3.9.12\bin\mvn.cmd
set NPM_CMD=npm
set EMBED_PYTHON=D:\Miniconda\envs\reading_system\python.exe
set EMBED_SCRIPT=%ROOT%semantic_retrieval\embedding_service.py

REM ===== PostgreSQL Configuration =====
set PG_HOST=localhost
set PG_PORT=5432
set PG_DB=reading_db
set PG_USER=postgres
set PG_PASSWORD=123456
set PG_INSTALL_DIR=D:\postgreSQL
set PG_SERVICE_NAME=postgresql-x64-18

REM ===== Validate Tools =====
if not exist "%MAVEN_CMD%" (
  echo ERROR: Maven not found at "%MAVEN_CMD%"
  pause
  exit /b 1
)
if not exist "%EMBED_PYTHON%" (
  echo ERROR: Python not found at "%EMBED_PYTHON%"
  pause
  exit /b 1
)
if not exist "%EMBED_SCRIPT%" (
  echo ERROR: Embedding script not found at "%EMBED_SCRIPT%"
  pause
  exit /b 1
)

echo ============================================================
echo Starting Smart Reading System...
echo ============================================================
echo.

REM ===== Step 1: Start PostgreSQL =====
echo [1/4] Starting PostgreSQL database...
if exist "%PG_INSTALL_DIR%\bin\pg_ctl.exe" (
  net start %PG_SERVICE_NAME% >nul 2>&1
  if errorlevel 1 (
    "%PG_INSTALL_DIR%\bin\pg_ctl.exe" -D "%PG_INSTALL_DIR%\data" start >nul 2>&1
  )
)

echo.
echo [1.5/4] Checking PostgreSQL readiness (max 60 seconds)...
set PG_READY=0
for /l %%i in (1,1,30) do (
  timeout /t 2 /nobreak >nul
  powershell -NoProfile -Command "try { $c = New-Object System.Net.Sockets.TcpClient; $c.Connect('%PG_HOST%', %PG_PORT%); $c.Close(); exit 0 } catch { exit 1 }" >nul 2>&1
  if not errorlevel 1 (
    set PG_READY=1
    goto PG_OK
  )
)

:PG_OK
if "!PG_READY!"=="0" (
  echo ERROR: PostgreSQL failed to start on %PG_HOST%:%PG_PORT%. Check service "%PG_SERVICE_NAME%".
  pause
  exit /b 1
)
echo PostgreSQL is ready.

REM ===== Step 2: Start Backend =====
echo [2/4] Starting Spring Boot backend...
echo Opening in new window...
start "SmartReading Backend" cmd /k "cd /d %ROOT%reading-system-spring && %MAVEN_CMD% clean compile -DskipTests && %MAVEN_CMD% spring-boot:run"

echo.
echo [2.5/4] Waiting for backend to be ready (max 120 seconds)...
set READY=0
for /l %%i in (1,1,60) do (
  timeout /t 2 /nobreak >nul
  powershell -NoProfile -Command "try { Invoke-WebRequest -UseBasicParsing -Uri http://127.0.0.1:8001/api/csrf/ -TimeoutSec 1 -ErrorAction Stop; exit 0 } catch { exit 1 }" >nul 2>&1
  if not errorlevel 1 (
    set READY=1
    goto BACKEND_OK
  )
)

:BACKEND_OK
if "!READY!"=="0" (
  echo ERROR: Backend failed to start. Check the backend window.
  pause
  exit /b 1
)
echo Backend is ready.
echo.

REM ===== Step 3: Start Embedding Service =====
echo [3/4] Starting embedding service...
set EMBED_ALREADY_RUNNING=0
powershell -NoProfile -Command "try { Invoke-WebRequest -UseBasicParsing -Uri http://127.0.0.1:8002/health -TimeoutSec 1 -ErrorAction Stop; exit 0 } catch { exit 1 }" >nul 2>&1
if not errorlevel 1 (
  set EMBED_ALREADY_RUNNING=1
)
if "!EMBED_ALREADY_RUNNING!"=="1" (
  echo Embedding service already running on 127.0.0.1:8002, skip starting a new instance.
) else (
  start "SmartReading Embedding" cmd /k "cd /d %ROOT% && %EMBED_PYTHON% %EMBED_SCRIPT%"
)

echo.
echo [3.5/4] Waiting for embedding service to be ready (max 60 seconds)...
set EMBED_READY=0
for /l %%i in (1,1,30) do (
  timeout /t 2 /nobreak >nul
  powershell -NoProfile -Command "try { Invoke-WebRequest -UseBasicParsing -Uri http://127.0.0.1:8002/health -TimeoutSec 1 -ErrorAction Stop; exit 0 } catch { exit 1 }" >nul 2>&1
  if not errorlevel 1 (
    set EMBED_READY=1
    goto EMBED_OK
  )
)

:EMBED_OK
if "!EMBED_READY!"=="0" (
  echo ERROR: Embedding service failed to start. Check the embedding window.
  pause
  exit /b 1
)
echo Embedding service is ready.
echo.

REM ===== Step 4: Start Frontend =====
echo [4/4] Starting Vue frontend...
set FRONTEND_ALREADY_RUNNING=0
powershell -NoProfile -Command "try { Invoke-WebRequest -UseBasicParsing -Uri http://127.0.0.1:5173/ -TimeoutSec 1 -ErrorAction Stop; exit 0 } catch { exit 1 }" >nul 2>&1
if not errorlevel 1 (
  set FRONTEND_ALREADY_RUNNING=1
)
if "!FRONTEND_ALREADY_RUNNING!"=="1" (
  echo Vue frontend already running on 127.0.0.1:5173, skip starting a new instance.
) else (
  start "SmartReading Frontend" cmd /k "cd /d %ROOT%reading-front && %NPM_CMD% run dev"
)

echo.
echo [4.5/4] Waiting for frontend to be ready (max 30 seconds)...
set FRONTEND_READY=0
for /l %%i in (1,1,15) do (
  timeout /t 2 /nobreak >nul
  powershell -NoProfile -Command "try { Invoke-WebRequest -UseBasicParsing -Uri http://127.0.0.1:5173/ -TimeoutSec 1 -ErrorAction Stop; exit 0 } catch { exit 1 }" >nul 2>&1
  if not errorlevel 1 (
    set FRONTEND_READY=1
    goto FRONTEND_OK
  )
)

:FRONTEND_OK
if "!FRONTEND_READY!"=="0" (
  echo ERROR: Frontend failed to start. Check the frontend window.
  pause
  exit /b 1
)
echo Frontend is ready.

REM ===== Open Browser =====
echo.
echo Opening browser...
start http://localhost:5173/login

echo.
echo ============================================================
echo System startup complete!
echo Backend: http://localhost:8001
echo Frontend: http://localhost:5173/login
echo ============================================================
echo.

endlocal
