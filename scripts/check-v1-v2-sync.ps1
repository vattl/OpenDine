param(
  [string]$StableRef = "v1/stable",
  [string]$V2Ref = "v2/integration"
)
$ErrorActionPreference = 'Stop'
function Resolve-Commit([string]$ref) {
  $value = git rev-parse --verify --end-of-options "${ref}^{commit}"
  if ($LASTEXITCODE -ne 0) { throw "Cannot resolve Git reference: $ref" }
  return $value
}
$stable = Resolve-Commit $StableRef
$v2 = Resolve-Commit $V2Ref
$behind = git rev-list --count "$v2..$stable"
if ($LASTEXITCODE -ne 0) { throw "Cannot compare V1 and V2 history" }
Write-Output "StableRef=$StableRef Commit=$stable"
Write-Output "V2Ref=$V2Ref Commit=$v2"
Write-Output "CommitsToSync=$behind"
if ([int]$behind -gt 0) {
  Write-Output "Pending commits:"
  git log --oneline "$v2..$stable"
  exit 2
}
Write-Output "V2 is up to date with stable ref."
exit 0
