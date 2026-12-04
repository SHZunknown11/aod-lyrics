@echo off
title AOD Lyrics - phone log (close this window to stop)
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0tools\phonelog.ps1"
pause
