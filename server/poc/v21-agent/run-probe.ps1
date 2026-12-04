param([Parameter(Mandatory=$true)][ValidateSet('langchain4j','spring-ai')][string]$Framework)
$ErrorActionPreference = 'Stop'
$project = $PSScriptRoot
$out = Join-Path $project "target/$Framework"
New-Item -ItemType Directory -Path $out -Force | Out-Null
$cpFile = Join-Path $out 'classpath.txt'
mvn -o -f (Join-Path $project 'pom.xml') "-P$Framework" org.apache.maven.plugins:maven-dependency-plugin:3.7.0:build-classpath "-Dmdep.outputFile=$cpFile"
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
javac -encoding UTF-8 -d $out (Join-Path $project 'MerchantFrameworkProbe.java')
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
$cp = "$out$([IO.Path]::PathSeparator)$(Get-Content -Raw -LiteralPath $cpFile)".Trim()
java -cp $cp MerchantFrameworkProbe $Framework (Join-Path $project 'merchant-intents.tsv')
exit $LASTEXITCODE
