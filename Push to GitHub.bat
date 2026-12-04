@echo off
title Push AOD Lyrics to GitHub
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0tools\push.ps1"
echo.
pause
