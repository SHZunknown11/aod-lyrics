@echo off
cd /d "%~dp0backend"
powershell -NoProfile -ExecutionPolicy Bypass -File "deploy.ps1"
pause
