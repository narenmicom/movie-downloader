@echo off
setlocal
cd /d "%~dp0"
javaw.exe -cp "lib\*" house.movies.MainKt %*
