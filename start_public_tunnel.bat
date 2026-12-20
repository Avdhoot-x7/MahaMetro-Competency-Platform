@echo off
setlocal enabledelayedexpansion
title Maha Metro Competency Portal - Public Link Launcher

echo =====================================================================
echo    MAHA METRO COMPETENCY PLATFORM - WEBSITE ^& CLOUDFLARE LAUNCHER
echo =====================================================================
echo.

cd /d "%~dp0"

set "APP_PORT="

echo [1/3] Checking if Maha Metro website is already running...
for %%P in (8081 8080) do (
    if not defined APP_PORT (
        powershell -NoProfile -Command "try { $r = Invoke-WebRequest -Uri 'http://127.0.0.1:%%P/actuator/health' -UseBasicParsing -TimeoutSec 2; if ($r.StatusCode -eq 200 -and [System.Text.Encoding]::UTF8.GetString($r.Content) -match 'UP') { exit 0 } else { exit 1 } } catch { exit 1 }" >nul 2>nul
        if not errorlevel 1 (
            set "APP_PORT=%%P"
        )
    )
)

if defined APP_PORT (
    echo [OK] Website is already UP on http://127.0.0.1:!APP_PORT!
    goto :START_TUNNEL
)

echo [INFO] Website is not running yet. Starting local server...
set "JAVA_EXE=java"
if exist "C:\Program Files\Eclipse Adoptium\jdk-17.0.21.9-hotspot\bin\java.exe" (
    set "JAVA_EXE=C:\Program Files\Eclipse Adoptium\jdk-17.0.21.9-hotspot\bin\java.exe"
) else (
    where java >nul 2>nul
    if errorlevel 1 (
        echo [ERROR] Java 17 not found in PATH.
        pause
        exit /b 1
    )
)

set "WAR_PATH="
if exist "competency-platform\target\competency.war" set "WAR_PATH=competency-platform\target\competency.war"
if not defined WAR_PATH if exist "target\competency.war" set "WAR_PATH=target\competency.war"
if not defined WAR_PATH (
    echo [ERROR] competency.war not found. Run run_local.bat or mvnw package first.
    pause
    exit /b 1
)

netstat -ano | findstr ":8080 " | findstr "LISTENING" >nul 2>nul
if errorlevel 1 (
    set "APP_PORT=8080"
) else (
    netstat -ano | findstr ":8081 " | findstr "LISTENING" >nul 2>nul
    if errorlevel 1 (
        set "APP_PORT=8081"
    ) else (
        set "APP_PORT=8082"
    )
)

echo [INFO] Launching Spring Boot server on port !APP_PORT! in a separate window...
start "Maha Metro Website (:!APP_PORT!)" cmd /k ""!JAVA_EXE!" -jar "!WAR_PATH!" --spring.profiles.active=dev --server.port=!APP_PORT!"

echo [INFO] Waiting for website health check on http://127.0.0.1:!APP_PORT!/actuator/health ...
powershell -NoProfile -Command "for ($i=0; $i -lt 60; $i++) { try { $r = Invoke-WebRequest -Uri 'http://127.0.0.1:!APP_PORT!/actuator/health' -UseBasicParsing -TimeoutSec 2; if ($r.StatusCode -eq 200) { exit 0 } } catch {}; Start-Sleep -Seconds 2 }; exit 1"
if errorlevel 1 (
    echo [ERROR] Website did not become healthy in time. Check the server window.
    pause
    exit /b 1
)
echo [OK] Website is UP on http://127.0.0.1:!APP_PORT!

:START_TUNNEL
echo.
echo [2/3] Locating cloudflared...
set "CF_EXE="
where cloudflared >nul 2>nul
if not errorlevel 1 (
    for /f "delims=" %%I in ('where cloudflared') do (
        if not defined CF_EXE set "CF_EXE=%%I"
    )
)
if not defined CF_EXE if exist "C:\Program Files (x86)\cloudflared\cloudflared.exe" set "CF_EXE=C:\Program Files (x86)\cloudflared\cloudflared.exe"
if not defined CF_EXE if exist "C:\Program Files\cloudflared\cloudflared.exe" set "CF_EXE=C:\Program Files\cloudflared\cloudflared.exe"

if not defined CF_EXE (
    echo [ERROR] cloudflared.exe was not found. Install via: winget install Cloudflare.cloudflared
    pause
    exit /b 1
)
echo [OK] Using: "!CF_EXE!"

echo.
echo [3/3] Starting Cloudflare public HTTPS tunnel for http://127.0.0.1:!APP_PORT! ...
echo Keep this window open while testing. Your browser will open automatically once the URL appears.
echo.

powershell -NoProfile -ExecutionPolicy Bypass -Command "$cf = '!CF_EXE!'; $port = '!APP_PORT!'; $opened = $false; & $cf tunnel --url ('http://127.0.0.1:' + $port) --no-autoupdate 2>&1 | ForEach-Object { $line = $_.ToString(); Write-Host $line; if (-not $opened -and $line -match 'https://[a-zA-Z0-9-]+\.trycloudflare\.com') { $url = $Matches[0]; $opened = $true; Write-Host ''; Write-Host ('=== LIVE PUBLIC LINK: ' + $url + ' ===') -ForegroundColor Green; Write-Host ''; Start-Process $url } }"

echo.
echo Tunnel stopped.
pause
