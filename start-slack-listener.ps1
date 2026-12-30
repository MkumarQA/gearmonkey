# Listens in the Slack channel and runs test cases on this PC. Stop with Ctrl+C.
# Compiled into .slack-listener\ because every test run does "mvn clean" (which deletes target\).
Set-Location $PSScriptRoot
$src = "src\main\java\com\gearmonkey"
javac -d .slack-listener "$src\utilis\Env.java" "$src\notify\Json.java" "$src\notify\SlackClient.java" "$src\notify\SlackConfig.java" "$src\notify\SlackCommandListener.java"
if ($LASTEXITCODE -ne 0) { Write-Host "LISTENER: compile failed"; exit 1 }
java -cp .slack-listener com.gearmonkey.notify.SlackCommandListener
