param(
    [ValidateSet('debug', 'release', 'lanRelease', 'locationLanRelease', 'fullLanRelease')]
    [string]$Variant = 'debug'
)

$ErrorActionPreference = 'Stop'
$gradle = Join-Path $PSScriptRoot 'gradlew.bat'
if (-not (Test-Path -LiteralPath $gradle)) {
    throw "Gradle Wrapper not found: $gradle"
}
$task = 'assemble' + $Variant.Substring(0, 1).ToUpperInvariant() + $Variant.Substring(1)
& $gradle --project-dir $PSScriptRoot $task
if ($LASTEXITCODE -ne 0) {
    throw "Gradle task failed: $task (exit code $LASTEXITCODE)"
}
