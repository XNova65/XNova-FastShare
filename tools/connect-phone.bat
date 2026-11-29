@echo off
rem Double-click to connect an Android phone by scanning a QR code. Options are passed on, e.g. --timeout 300
python "%~dp0adb_qr_connect.py" %*
echo.
pause
