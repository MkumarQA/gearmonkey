## Slack notifications

After every suite run the framework posts **one summary message** to a Slack channel and
uploads into its **thread**:

- the `Regression-Report-*.xlsx` written by this run (an older report is never sent)
- the run's video(s) `target\videos\<timestamp>\*.webm` (only if under `SLACK_MAX_VIDEO_MB`)
- on failure, the screenshots `target\*.png` created during this run

The message shows the environment, test names, PASS/FAIL, duration, passed/failed/skipped counts,
last completed stage, the failed stage, DB-check totals, the customer ID, the mobile number
masked to its last 4 digits, and the first failure message (max 300 characters, with OTPs,
tokens, PAN and long numbers hidden).

A Slack problem never fails or hangs the run (sending stops after 10 minutes at most). You get one line per outcome, such as
`SLACK: summary posted`, `SLACK: uploaded Regression-Report-...xlsx (230 KB)`, or
`SLACK WARNING: <reason>`.

### 1. Create the Slack app (one time)

1. Go to https://api.slack.com/apps, choose **Create New App**, then **From scratch**. Name it `GearMonkey Bot` and pick your workspace.
2. Open **OAuth & Permissions**, go to **Bot Token Scopes**, and add:
   - `chat:write`
   - `files:write`
   - `channels:read`
3. Click **Install to Workspace** and copy the **Bot User OAuth Token** (`xoxb-...`).
4. In Slack, open the channel and type `/invite @GearMonkey Bot`.
5. To get the channel ID, click the channel name; the ID (`C0...`) is at the bottom of the About tab.

### 2. Settings in `.env` (project root, never committed)

```
SLACK_ENABLED=true
SLACK_BOT_TOKEN=xoxb-your-token
SLACK_CHANNEL_ID=C0123456789
SLACK_UPLOAD_VIDEO=true
SLACK_MAX_VIDEO_MB=100
SLACK_NOTIFY_ON=always
```

| Key | Default | Meaning |
|---|---|---|
| `SLACK_ENABLED` | `false` | Anything except `true` turns notifications off completely |
| `SLACK_BOT_TOKEN` | – | Bot token, stays in `.env` only |
| `SLACK_CHANNEL_ID` | – | Channel ID, not the channel name |
| `SLACK_UPLOAD_VIDEO` | `true` | `false` skips the video |
| `SLACK_MAX_VIDEO_MB` | `100` | Bigger videos are not uploaded; the thread says so |
| `SLACK_NOTIFY_ON` | `always` | `failure` = only notify when a test or setup method failed |

The environment name in the message comes from the `ENV` (or `ENVIRONMENT`) key in `.env`.

### 3. Check the setup without running tests (PowerShell)

```powershell
mvn -q compile org.codehaus.mojo:exec-maven-plugin:3.5.0:java "-Dexec.mainClass=com.gearmonkey.notify.SlackNotifier"
```

Expected output: `SLACK: summary posted` and `SLACK: uploaded gearmonkey-slack-smoke-....txt (1 KB)`.
The channel then has a smoke-test message with a text file in its thread.

### 4. Run a test with notifications

```powershell
mvn clean test "-Dtest=LoginTest#testcase1"
```

### Troubleshooting (the SLACK WARNING line tells you which)

| Warning contains | Fix |
|---|---|
| `invalid_auth` / `not_authed` | Wrong or expired `SLACK_BOT_TOKEN` |
| `channel_not_found` | Wrong `SLACK_CHANNEL_ID`, or the bot isn't invited to a private channel |
| `not_in_channel` | Run `/invite @GearMonkey Bot` in the channel |
| `missing_scope` | Add the scope listed above, then **reinstall** the app |
| `is over SLACK_MAX_VIDEO_MB` | Raise the limit or set `SLACK_UPLOAD_VIDEO=false` |

### 5. Run test cases from Slack

Any member of the channel can type: `run testcase1`, `run testcase2`, `run testcase3`,
`run testcase4` (1, 2 and 3 in parallel), `status`, `help`. One run at a time.

1. In the Slack app, add the bot scope `channels:history` (private channel: `groups:history`), then **reinstall** the app.
2. On the test PC (on, awake, unlocked, VPN connected), in the window where the DB, Lendez and OTP values are set:

```powershell
powershell -ExecutionPolicy Bypass -File .\start-slack-listener.ps1
```

The log of a Slack-started run is `run-slack.log`. Keep the window open; closing it stops the listener.
