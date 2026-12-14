@echo off
setlocal
pushd "%~dp0"
if not exist "runtime\bin\javaw.exe" (
    echo Extract the entire ZIP before launching RMS.
    pause
    exit /b 1
)
start "" "runtime\bin\javaw.exe" -Xmx1536m -cp "lib\*" com.matrixeater.src.MainFrame %*
popd
