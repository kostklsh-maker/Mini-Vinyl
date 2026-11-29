@echo off
rem ClaudeClock: остановить помощника и убрать из автозагрузки.
chcp 65001 >nul
powershell -NoProfile -ExecutionPolicy Bypass -Command ^
  "Get-CimInstance Win32_Process | Where-Object { $_.CommandLine -like '*claude_clock.py*' } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force };" ^
  "Remove-Item -ErrorAction SilentlyContinue ([Environment]::GetFolderPath('Startup') + '\ClaudeClock.lnk')"
echo Помощник остановлен и убран из автозагрузки.
pause
