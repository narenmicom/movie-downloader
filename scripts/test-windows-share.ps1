$ErrorActionPreference = 'Stop'
$env:FAMILY_TEST_SMB_SHARE = "MovieTest-$([guid]::NewGuid())"
$root = Join-Path $env:RUNNER_TEMP $env:FAMILY_TEST_SMB_SHARE
$env:FAMILY_TEST_SMB_FOLDER = (New-Item -Type Directory -Path (Join-Path $root Movies) -Force).FullName
New-SmbShare -Name $env:FAMILY_TEST_SMB_SHARE -Path $root -ReadAccess ([System.Security.Principal.WindowsIdentity]::GetCurrent().Name) -ErrorAction Stop
try {
  ./gradlew :windowsApp:test --rerun --tests '*MovieLibraryTest.discoversTheWindowsRunnerShare'
  if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
} finally {
  Remove-SmbShare -Name $env:FAMILY_TEST_SMB_SHARE -Force
  Remove-Item -LiteralPath $root -Recurse
}
