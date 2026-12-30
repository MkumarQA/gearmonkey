# Gear Monkey Playwright framework (Java 17, Maven, TestNG, Playwright)

Full project knowledge is in the KT document:

@KT_GearMonkey_Playwright.md

## Always
- Windows + PowerShell. Run Maven from the project root: `cd "C:\Users\manojkumar.goud\Gear_monkey_plywright"`.
- Read the real source before editing. Make the smallest possible change. Do not change existing behavior unless asked.
- Never print, log, store or commit secrets (tokens, passwords, OTPs, PAN, account numbers, full mobile numbers).
  The EBV token stays in `.env` only and must never be generated in code.
- EBV API: header is `AccessToken` with the raw token (not `Authorization: Bearer`).
- Zoop "Sign now": scroll to the bottom, then use a real click (never a script click).
- Do not register a second Playwright dialog handler (the "Task completed." alert is already accepted).
- After code changes run `mvn clean test-compile`, and tell me which log lines prove it worked.
- Commit to git (or copy the file to `.bak`) before overwriting any file.
