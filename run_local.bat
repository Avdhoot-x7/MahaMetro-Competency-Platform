@echo off
setlocal enabledelayedexpansion
title Maha Metro Competency Assessment Platform - Local Server

echo =====================================================================
echo       MAHA METRO COMPETENCY ASSESSMENT PLATFORM - LOCAL RUNNER
echo =====================================================================
echo.

cd /d "%~dp0"
if exist "competency-platform" (
    cd /d "%~dp0competency-platform"
)

echo [1/4] Checking Java 17 runtime...
set "JAVA_EXE=java"
if exist "C:\Program Files\Eclipse Adoptium\jdk-17.0.21.9-hotspot\bin\java.exe" (
    set "JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-17.0.21.9-hotspot"
    set "JAVA_EXE=C:\Program Files\Eclipse Adoptium\jdk-17.0.21.9-hotspot\bin\java.exe"
) else (
    where java >nul 2>nul
    if errorlevel 1 (
        echo [ERROR] Java not found in PATH. Please install Java 17 and try again.
        pause
        exit /b 1
    )
)
"%JAVA_EXE%" -version
echo.

echo [2/4] Checking MySQL database (port 3306)...
netstat -ano | findstr ":3306 " | findstr "LISTENING" >nul 2>nul
if errorlevel 1 (
    echo [WARN] MySQL does not appear to be listening on port 3306.
    echo Attempting to start MySQL80 service...
    net start MySQL80 >nul 2>nul
    timeout /t 2 /nobreak >nul
)
netstat -ano | findstr ":3306 " | findstr "LISTENING" >nul 2>nul
if errorlevel 1 (
    echo [ERROR] MySQL is not running on port 3306. Please start MySQL80 and try again.
    pause
    exit /b 1
)
echo [OK] MySQL is running on port 3306.
echo.

echo [3/4] Checking application WAR package...
if not exist "target\competency.war" (
    echo WAR not found. Building project with Maven wrapper...
    call mvnw.cmd clean package -DskipTests
    if errorlevel 1 (
        echo [ERROR] Maven build failed.
        pause
        exit /b 1
    )
) else (
    echo [OK] Found target\competency.war
)
echo.

echo [4/4] Checking port 8080 and starting Maha Metro Platform...
netstat -ano | findstr ":8080 " | findstr "LISTENING" >nul 2>nul
if not errorlevel 1 (
    echo [INFO] Port 8080 is already in use. Stopping previous Java server instance...
    powershell -NoProfile -Command "Get-NetTCPConnection -LocalPort 8080 -State Listen -ErrorAction SilentlyContinue | ForEach-Object { $p = Get-Process -Id $_.OwningProcess -ErrorAction SilentlyContinue; if ($p -and $p.ProcessName -eq 'java') { Stop-Process -Id $p.Id -Force } }"
    timeout /t 2 /nobreak >nul
)

netstat -ano | findstr ":8080 " | findstr "LISTENING" >nul 2>nul
if not errorlevel 1 (
    echo [ERROR] Port 8080 is still occupied by another application. Close it and retry.
    pause
    exit /b 1
)

echo Launching http://localhost:8080 ...
echo The browser will open automatically as soon as the server is ready.
echo Press Ctrl+C in this window to stop the server anytime.
echo.

start "" powershell -NoProfile -Command "for ($i=0; $i -lt 45; $i++) { try { $r = Invoke-WebRequest -Uri 'http://localhost:8080/login' -UseBasicParsing -TimeoutSec 2; if ($r.StatusCode -eq 200) { Start-Process 'http://localhost:8080'; break } } catch {}; Start-Sleep -Seconds 1 }"

"%JAVA_EXE%" -jar target\competency.war --spring.profiles.active=dev
if errorlevel 1 (
    echo.
    echo [ERROR] Server stopped unexpectedly with exit code %ERRORLEVEL%.
)

pause
