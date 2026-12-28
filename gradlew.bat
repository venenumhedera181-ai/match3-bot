@echo off
set DIRNAME=%~dp0
if exist "%DIRNAME%gradle\wrapper\gradle-wrapper.jar" (
  java -Xmx2048m -jar "%DIRNAME%gradle\wrapper\gradle-wrapper.jar" %*
) else (
  gradle %*
)
