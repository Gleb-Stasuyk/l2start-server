@echo off
setlocal EnableDelayedExpansion
cd /d "%~dp0"
rem l2start-server in Docker: start.  Usage: start.bat [solo^|online] [arena] [rebuild]   (arguments in any order)
rem   arena   = also start the second game server "Arena" (compose profile arena, profiles\arena.env): login 2106 is shared,
rem             Sieghardt stays on 7777, Arena listens on 7778. "start.bat arena" = "start.bat solo arena".

set "PROFILE=solo"
set "ARENA="
set "BUILD="
for %%A in (%*) do (
  if /i "%%~A"=="arena" (
    set "ARENA=1"
  ) else if /i "%%~A"=="rebuild" (
    set "BUILD=--build"
  ) else (
    set "PROFILE=%%~A"
  )
)
if not exist "profiles\%PROFILE%.env" (
  echo Unknown profile "%PROFILE%". Use: start.bat solo   or   start.bat online   [arena] [rebuild]
  exit /b 1
)

docker info >nul 2>&1
if errorlevel 1 (
  echo Docker Desktop is not running. Start it and try again.
  pause
  exit /b 1
)

set "ENVFILES=--env-file profiles\%PROFILE%.env"
set "PROFARG="
if defined ARENA (
  set "ENVFILES=%ENVFILES% --env-file profiles\arena.env"
  set "PROFARG=--profile arena"
)
if exist ".env" set "ENVFILES=%ENVFILES% --env-file .env"

rem Before rebuild: dump DB so a bad compose/rebuild cannot wipe characters unnoticed.
rem (backup-db.bat dumps the main database l2start only; the arena database l2arena is not part of it yet.)
if defined BUILD (
  call "%~dp0backup-db.bat" %PROFILE%
  if errorlevel 1 (
    echo Backup failed — rebuild aborted. Fix DB / Docker, or run without rebuild.
    pause
    exit /b 1
  )
)

rem Ports 2106/7777 are shared with the old servers (l2-*, lw-*): only one server can run.
set "BUSY="
for /f %%N in ('docker ps --format "{{.Names}}" ^| findstr /x "l2-login l2-game lw-login lw-game"') do set "BUSY=!BUSY! %%N"
if defined BUSY (
  echo These containers are running and use ports 2106/7777:%BUSY%
  choice /c YN /m "Stop them now"
  if errorlevel 2 goto :abort
  docker stop%BUSY%
)

if defined ARENA (
  echo Starting l2start-server, profile %PROFILE% + arena: l2s-db, l2s-db-init, l2s-login, l2s-game, l2s-db-init-arena, l2s-game-arena ...
) else (
  echo Starting l2start-server, profile %PROFILE%: l2s-db, l2s-db-init, l2s-login, l2s-game ...
)
docker compose %ENVFILES% %PROFARG% up -d %BUILD%
if errorlevel 1 (
  echo docker compose failed - see messages above.
  pause
  exit /b 1
)

echo Waiting for the game server (first start can take a few minutes) ...
call :waitc l2s-game
if errorlevel 1 goto :slow
if defined ARENA (
  call :waitc l2s-game-arena
  if errorlevel 1 goto :slow
)

:ready
echo.
echo l2start-server is up: login 127.0.0.1:2106, game 127.0.0.1:7777 (profile %PROFILE%)
if defined ARENA (
  echo Arena server: 127.0.0.1:7778 - server id 3, same accounts, own database l2arena
  echo Logs: docker logs -f l2s-game   /   docker logs -f l2s-game-arena
  echo Stop: stop.bat   - only Arena: stop.bat arena
) else (
  echo Logs: docker logs -f l2s-game
  echo Stop: stop.bat
)
pause
exit /b 0

:waitc
rem wait until container %1 is healthy (max 10 minutes)
set /a TRIES=0
:waitc_loop
set "HS="
for /f %%S in ('docker inspect -f "{{.State.Health.Status}}" %1 2^>nul') do set "HS=%%S"
if /i "%HS%"=="healthy" exit /b 0
set /a TRIES+=1
if %TRIES% GEQ 120 (
  set "SLOWC=%1"
  exit /b 1
)
ping -n 6 127.0.0.1 >nul
goto :waitc_loop

:slow
echo %SLOWC% is not ready after 10 minutes. Check: docker logs --tail 100 %SLOWC%
pause
exit /b 1

:abort
echo Cancelled. Stop the other server first, then run this again.
pause
exit /b 1
