# Gear Monkey Playwright Framework: Knowledge Transfer (KT)

> **How this document was made.** It was compiled from a long chat history (logs, screenshots, code that was pasted, decisions made). It is accurate about what was *seen*, but Claude must **verify every class, method name and locator against the real source code before editing**. Anything marked **(unverified)** was not seen in code. Section 13 lists the files that were never seen.
>
> **Secrets:** this file deliberately contains no passwords, tokens or API keys. Never add any.
>
> **Checked against the code on 2026-12-23:** the entries for `Env`, `PlaywrightFactory`/`RecordedSession`, `VerificationQueue` and the Slack classes, the testcase2 wiring status, and section 13 were corrected.

---

## 1. Purpose

End-to-end UI + DB + API regression automation of the **FlexSalary / Vivifi "Gear Monkey" instant-loan journey** on the **QA environment**: a customer registers, gets a loan offer, does Video KYC, e-signs, sets up an e-mandate, the back-office (Lendez) approves, and the customer repays. The test drives two browsers (customer + Lendez agent/admin), reads and writes the SQL Server DB, calls a few APIs, produces an **Excel report** and posts the result, the **recorded video** and screenshots to **Slack**.

## 2. Tech stack and environment

| Item | Value |
|---|---|
| Language / build | Java 17, Maven |
| Test framework | TestNG (surefire 3.5.4) |
| Browser automation | Playwright for Java |
| Database | Microsoft SQL Server, database `VivifiQA`, `mssql-jdbc`, reached over VPN |
| Report | Apache POI, one `.xlsx` per run |
| Notifications | Slack Web API (bot token), summary + files |
| OS / shell | Windows, PowerShell 5.1, VS Code |
| Project folder | `C:\Users\manojkumar.goud\Gear_monkey_plywright` |
| Maven coordinates | `com.gearmonkey` : `playwright-framework` : `1.0-SNAPSHOT` |
| Logging | No logger configured: everything is `System.out.println` (SLF4J/Log4j warnings in the console are harmless) |

## 3. How to run

Always `cd` into the project folder first (running Maven from the home folder gives "no POM in this directory").

```powershell
cd "C:\Users\manojkumar.goud\Gear_monkey_plywright"

# DB check only
mvn clean test "-Dtest=DBConnectionTest"

# End-to-end, testcase1 / testcase2
mvn clean test "-Dtest=LoginTest#testcase1"
mvn clean test "-Dtest=LoginTest#testcase2"

# Save the full log to a file without PowerShell's red NativeCommandError noise
cmd /c 'mvn clean test "-Dtest=LoginTest#testcase2" > run.log 2>&1'
Select-String -Path run.log -Pattern "EBV" | Select-Object -ExpandProperty Line

# Compile only
mvn clean test-compile
```

A full run takes **about 8 to 15 minutes**. Keep the PC awake (see section 11).

**testcase4 (2026-12-24)** = testcase1, 2 and 3 in parallel with one Excel report: `mvn clean test "-Dsurefire.suiteXmlFiles=testcase4.xml"`. Customer browsers run side by side; Video KYC, Verify Now, VCIP and Opens take turns (one shared Lendez account). Log lines of the three are mixed; screenshots in `target\` share names and can overwrite each other. testcase5 (a different flow) is still to come.

## 4. Configuration and secrets

**Rule: secrets live only in `.env` (project root, never committed) or in PowerShell environment variables. Never in code, JSON payloads, reports, logs or Slack messages.** Keep a committed `.env.example` with key names only, and `.env` in `.gitignore`.

`.env` (read by `com.gearmonkey.utils.Env`; the file is in the folder `utilis`, but its package is `utils`):

| Key | Meaning |
|---|---|
| `EBV_API_URL` | `https://stageapi.finextqa.xyz/api/EBV/SaveEBVReport` |
| `EBV_ACCESS_TOKEN` | EBV API token (a JWT, valid until 2037). **Stays in `.env`, never generated in code (decision, security).** |
| `SLACK_ENABLED`, `SLACK_BOT_TOKEN`, `SLACK_CHANNEL_ID`, `SLACK_UPLOAD_VIDEO`, `SLACK_MAX_VIDEO_MB`, `SLACK_NOTIFY_ON` | Slack notifier, read by `SlackConfig` (see `README-Slack.md`) |
| `ENV` | Environment name shown in the Slack message |

PowerShell environment variables (set in the same window you run `mvn` in; use **single quotes** for values with `$` or `;`):

| Variable | Meaning |
|---|---|
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | SQL Server connection, read by `DBConnection` |
| `LENDEZ_PASSWORD` | Password of the Lendez admin/agent user (user name is in the code, `manoj05`) |
| `CIBIL_POLL_MAX_SECONDS` | Wait for the CIBIL result popup (default 60; 120 is safer) |
| `ESIGN_STATUS_WAIT_SECONDS` | Max wait for "documents are being verified" (default 600) |
| `ESIGN_AFTER_SIGN_SECONDS` | Wait for the NSDL page after Zoop sign (default 120) |
| `VKYC_LAT`, `VKYC_LON` | Customer location for Video KYC (fallback 17.4221275, 78.3819117) |
| `VKYC_FAKE_CAMERA` | `false` to use the real camera and microphone; default is a fake one |

**Since 2026-12-24 all URLs, user names, passwords and keys are read from `.env`** (`BASE_URL`, `HOME_URL`, `LENDEZ_URL`, `ADMIN_URL`, `KOTAK_CALLBACK_URL`, `EBV_API_URL`, `LENDEZ_USER`, `LENDEZ_PASSWORD`, `DB_URL`, `DB_USER`, `DB_PASSWORD`, `OTP_DECRYPT_KEY`, the EBV token and the Slack keys). A blank or missing entry falls back to the environment variable of the same name. OTPs are never printed; mobile and account numbers are masked (`utils.Mask`).

## 5. Code map

Package `com.gearmonkey` under `src/main/java`, tests under `src/test/java/tests`:

| Class | Package | What it does |
|---|---|---|
| `DBConnection` | `db` | JDBC connection from `DB_URL/DB_USER/DB_PASSWORD` |
| `DBValidation` | `db` | Row/record checks, e.g. `isMobileNumberExists`, `isCanariFiStatus80` |
| `DBQueries` | `db` | Test-data inserts and updates, e.g. `simulateCkycForPan`, `updateVerificationStatusChangeDate`, `completeEsignInDb` |
| `OtpDb`, `OtpDecryptor` | `db` | Read the encrypted OTP from `vbtlog` and decrypt it (AES) |
| `RecordedSession` | `factory` | Customer browser of `LoginTest`, with video recording (`PlaywrightFactory` is in the same package, `LoginTest` does not use it) |
| `LoginPage`, `OtpPage` | `pages` | Customer login: language popup, cookies, mobile, terms, Proceed; OTP boxes |
| `CibilPage` | `pages` | Waits for the CIBIL result popup, clicks Proceed |
| `EbvPage` | `pages` | Paperless (EBV) path of testcase2 |
| `ProductSelectionPage` | `pages` | `confirmLoanAmount()` on the product selection page |
| `VideoKyc` | `pages` | Customer + Lendez agent Video KYC; `complete(page, id)` = short flow, `complete(page, id, true)` = extended |
| `VideoKycExtended` | `pages` | The 13-step extended Video KYC for testcase2, called by `VideoKyc` after Join |
| `VerificationQueue` | `pages` | Lendez "Verify Now" (admin) step: `verifyCustomer(...)` |
| `EsignPage` | `pages` | E-sign stage, NSDL kill, DB update, re-login; `acceptTerms()` |
| `RazorpayMandate` | `pages` | E-mandate via Razorpay (mock bank) |
| `VcipAudit` | `pages` | Lendez VCIP audit queue |
| `OpensQueue` | `pages` | Lendez Pending Opens queue |
| `MandateCheckStatus` | `pages` | Mandate Check Status, then payment page |
| `RepaymentPage` | `pages` | Repayment (UPI), polls for the Kotak row, calls the Kotak callback |
| `ExcelReport`, `ReportCollector`, `DbChecks` | `report` | Excel report, stage list and DB record checks |
| `SlackNotifier`, `SlackClient`, `SlackConfig`, `LogTap`, `RunResult`, `Json` | `notify` | Slack summary and file upload |
| `SlackTestNgBridge` | `notify` (under `src/test/java`) | Hands the TestNG results to `SlackNotifier`; called from `ReportListener` |
| `Env`, `mobienumberregistartion` | `utils` (folder `utilis`) | `.env` reader; `mobienumberregistartion.java` is an empty file (`LoginTest` generates the number) |
| `LoginTest` | `tests` | The flows: `testcase1`, `testcase2`, shared `runFlow` |
| `ReportListener` | `tests` | TestNG listener: writes the Excel report, triggers Slack |
| `DBConnectionTest`, `DBValidationTest` | `tests` | DB checks |

Resources: `src/test/resources/payloads/ebv-success.json` (EBV report body), `kotak-collect-callback.json` (Kotak callback body; values are set by key at runtime, no placeholders).

Outputs: `reports\Regression-Report-<yyyyMMdd-HHmmss>.xlsx`, `target\videos\<ts>\gearmonkey-1.webm`, `target\*.png` (failure screenshots).

## 6. End-to-end flows

### testcase1 (bank-statement upload path, the stable flow)

```
1  Login: language popup (English) -> cookie banner (Accept All) -> mobile number -> terms -> Proceed
2  OTP from DB (vbtlog, decrypt) -> six boxes #otp-1..#otp-6 -> Confirm OTP
3  Test data insert by customerID (MLModelResult, CIBILDATABASE rows)
4  Account creation page (names, DOB, email, PAN, address, pin, service info, employment, consents) -> Check Eligibility
5  CIBIL popup (poll) -> Proceed (#btnProcessCibilHit)
6  Personal details (employer, salary date, joining date, bank details, emergency contact) -> Submit
7  Documents: Upload Bank Statements -> upload files -> CKYC DB steps -> DB CHECK (7 tables) -> Finish
8  Video KYC (customer waits; agent in Lendez joins; steps; Finish)
9  Verify Now (Lendez admin): Accepted + Regular Income -> Save & Send
10 E-sign (EsignPage.completeEsign): status timer -> Proceed -> product selection -> terms -> e-sign -> Zoop -> NSDL kill -> DB update -> re-login
11 E-Mandate (RazorpayMandate)
12 VCIP audit (VcipAudit)
13 Pending Opens queue (OpensQueue)
14 Check Status (MandateCheckStatus) -> home page -> payment
15 Repayment (RepaymentPage): UPI -> Verify and Pay -> Kotak collect callback
16 Excel DB report; Slack notification
```

### testcase2 (paperless EBV path), target flow decided by the user

```
Login ... documents page (same as testcase1 up to step 6)
Documents page: click "YES! Paperless" (EbvPage.completePaperless)
 |
 +-- EBV works (status 80) --> logout + login again --> Product selection --> CKYC update (DB, same as testcase1) --> MITC
 |                 --> Video KYC EXTENDED (13 steps) --> E-sign (starts at "Proceed To E-Sign")
 |
 +-- EBV does not work --> Video KYC (original) --> Verify Now --> E-sign (full, starts at status timer)

Both paths: E-Mandate --> VCIP audit --> Opens queue --> Check Status --> home page --> payment
```

**Wiring status (2026-12-23):** the "EBV works" path is wired in `LoginTest.runFlow` and compiles, but has **not yet passed in a real run** (see section 11, item 12). When EBV fails, the code uploads the bank statements first (same as testcase1) and then continues with Video KYC (original) and Verify Now.

### testcase3 (Verify Now before Video KYC), flow given by the user on 2026-12-24

```
Login ... upload documents (no CKYC update here) --> logout --> Verify Now --> CKYC update --> login again
 --> Product selection --> MITC --> Video KYC EXTENDED --> E-sign (starts at "Proceed To E-Sign") --> E-Mandate
 --> VCIP audit --> Opens queue --> Check Status --> home page --> payment
```

VCIP audit and Opens queue were not in the user's description; they are kept as in testcase1/2 (the loan is disbursed there). Wired in `LoginTest.runFlow` (`verifyFirst`), not yet run for real.

## 7. Stage details and locators

(Verified from logs/screenshots unless marked.)

**Customer login:** `#english-language` (language popup), `input[type='tel']` (mobile), then OTP screen URL `.../CustomerLogin/ConfirmOTPScreen`. OTP boxes `#otp-1`..`#otp-6`, button "Confirm OTP". Account creation lands on `.../OnlineRegistration/RegisterCustomer?ID=AccountCreation`. CIBIL: `.../OnlineRegistration/CibilPopup`, button `#btnProcessCibilHit`. Documents: `.../RegisterCustomer/DocumentDetails`.

**EBV (`EbvPage.completePaperless`):** click text "Paperless & Fastest Approval" -> read `RequestCode` from `CanariFi` -> take `ebv-success.json`, set `CustomerIdentifier` and `RequestCode` by key -> POST to `EBV_API_URL` with headers `Content-Type: application/json` and **`AccessToken: <raw token>`** (no `Bearer`, not `Authorization`). A `401` stops the run with a clear message. Other non-2xx returns `false` (fallback). After 2xx: wait up to 60 s for `CanariFiStatus = 80`, then log out, log in again, and wait up to 120 s for the product page. Note: `#ILChooseloan` exists **twice** on that page; only `[data-type='Without_Slider']` is visible, so a plain `#ILChooseloan` wait can fail (the code uses `#ILChooseloan:visible`).

**Video KYC (original, per `VideoKyc`):** customer clicks Start Video KYC at `.../CustomerVkyc/ShowVideoKycView`, waits on "Waiting for agent to connect". Agent: `https://finextqa.xyz/Admin/Lendez` -> Pending VKYC -> search customer ID -> Join -> interface `.../pikfiadmin/vkycv1/agentindex?...`. Steps: language English, Save & Next x3, Location and Photo (Capture Image, checkbox), Capture PAN Card (2 checkboxes), KYC Verification (three Yes radios `customerNameYes_Kyc`, `dobYes_Kyc`, `currentAddressYes_Kyc`, Document Type select -> `AadhaarFront`, Submit), Finish -> native alert "Task completed." (accepted by an existing dialog handler; **do not register a second handler**). Fake camera/mic and permissions are granted by the code.

**Video KYC EXTENDED (`VideoKycExtended.run()`), 13 wizard steps.** The wizard is a jQuery-Steps control: current step = `section.body.current` with id `example-vertical-p-N` (step = N+1); title in `.agentTaskName`; Save & Next = `a.vkycActionNext`; Finish = `a.vkycActionFinish`.

| # | Screen | Action |
|---|---|---|
| 1 | Language | pick an option in the dropdown (select2) |
| 2-4 | | Save & Next |
| 5 | Location and Photo | `.capImgBtn` -> popup: tick `#disclaimer` -> `button.btn-save` ("Save Image") |
| 6 | Capture PAN Card | `.capImgBtn` -> popup: tick both checkboxes -> Save Image |
| 7 | KYC Document | select type (Driving License) -> front `.capImgBtn` (popup: random value into `#IDNumber`, tick `#disclaimer`, Save Image) -> back `.capImgBackBtn` (ID prefilled, tick, Save Image) |
| 8 | Capture Address Proof | select type (Aadhar Card) -> front: popup radio `#addressProofDetailsYes`, tick `#approveDocumentDisclaimer` and `#approveImageDisclaimer`, Save Image -> back: radio already set, tick both, Save Image |
| 9 | MITC | popup: close with `button.close` (x) |
| 10 | KFS | popup `#myKFCModal`: close with `button.close` (x) |
| 11 | | Save & Next |
| 12 | Self Declaration | tick `#selfdeclarationcheckbox` |
| 13 | Esign | `a.vkycActionFinish`, then wait 10 seconds |

Save & Next retries until the step number really changes (the page refuses while the customer's location has not arrived).

**Verify Now (Lendez admin, `https://finextqa.xyz/admin/adminhome`):** Verify Now tile -> filter Regular / All / Salaried -> search customer -> click the CustomerID cell -> Salary Mode "Bank Deposit", Account Type "Savings", status Accepted, income "Regular Income" -> Save & Send -> popups: warning "Yes", then success "OK".

**E-sign (`EsignPage`):** 1) wait for `#timer`, then `#checkStatus` (pointer-events none until the timer ends) -> 2) `#ProceedBtn` on "You are 1 step closer to your credit" -> 3) `.../LoanInstallment/CongratulationsILV1`, `#ILChooseloan` -> 4) `.../ShowMITCPreviewPageForPWA`, `#ProceedBtn` -> 5) `#eSignOptionSelected` -> 6) `button.eConsentAccept-Done` -> 7) `button.eAgreementAccept-Proceed` -> 8) Zoop viewer `esign.zoop.plus`: **scroll to the bottom, then a real click on "Sign now"** (a script click does nothing), then "Proceed" in the popup -> 9) NSDL portal `esign.egov.proteantech.in/nsdl-esp`: close all other tabs, blank the main tab, clear cookies (logout) -> 10) `DBQueries.completeEsignInDb(customerId)` (newest `AadhaarAPIEsign` row gets `EsignStatus = 4`) -> 11) log in again (OTP newer than the baseline timestamp) -> lands on E-Mandate.

**E-Mandate (`RazorpayMandate`):** E-MANDATE -> readonly input `bank_account.account_type` -> Savings Account -> Debit Card -> Authenticate -> "Bank verification needed" Continue -> demo bank popup window Success -> "Thank you! Your E-Mandate has been Registered" -> OK `a.popupDialogYes.LgBtnGreen` -> logout -> login again.

**VCIP audit (`VcipAudit`):** Lendez -> VCIP Audit tile -> filters Product All, EBV All, Loan All, KYC Regular, Verification Regular, default dates -> Launch Queue -> search customer -> View -> Customer Application = Approve -> Submit & back to Queue -> comment "approve" -> Add Comment -> Dashboard.

**Pending Opens (`OpensQueue`):** Pending Opens tile -> Product **FlexPay** (All shows nothing), FlowType Origination, Flow Status Both, Pending Status Regular (default; **do not click that radio by id**, the "Regular" label's `for=` points to a hidden radio), 7 days -> Launch Queue -> search customer -> View -> Customer Application = Approved -> Submit & back -> popup "Loan Amount Disbursed Successfully" OK. Then the customer tab `MandateCheckStatusPageForPWA` waits for the timer and clicks Check Status.

**Repayment (`RepaymentPage`):** `CustomerAccountSummary` -> `#repayDues` -> installment card -> `#payAmountBtn` -> `#UpiId` (any UPI id) -> `#verifyAndPayBtn` -> polling page. Then wait up to 90 s for a `KotakPaymentTransaction` row with the Kotak transaction id for the customer, and `POST https://stageapi.finextqa.xyz/api/KotakCollectCalback/Post` with body from `kotak-collect-callback.json` (`transactionid` from `KotakPaymentTransaction.KotakTransactionID`, `transactionreferencenumber` from `TransactionReferenceNumber`, `amount` from `Amount`, rows by customerID). Expect HTTP 200 and the receipt page.

## 8. Database facts

- **OTP:** table `vbtlog` (`phonenumber`, `verificationcode` encrypted, AES). On re-login the OTP must be **newer than the newest row that existed before that login**.
- **Customer lookup:** `customerphone.customerID` by `phonenumber`.
- **EBV:** `CanariFi` holds the `RequestCode` for the customer; after a successful `SaveEBVReport` the status becomes **80**.
- **CKYC (document step):** update `CustomerCKYCData`, insert `CustomerDocument`.
- **Document-step DB check (7 tables):** `customer`, `CustomerVehicleServiceData`, `customerincome`, `customeraddress`, `customeridentity`, `customerbank`, `CustomerDocument`.
- **After Video KYC:** `customer.VerificationStatusChangeDate` is updated before Verify Now.
- **E-sign:** newest `AadhaarAPIEsign` row -> `EsignStatus = 4`.
- **Full report check list (one row per table, PASS if rows exist, otherwise `Record not inserted`):** `CustomerVehicleServiceData`, `CustomerIncomeVerificationLog`, `CustomerEligibility`, `MLModelResult`, `Customer`, `CustomerPhone`, `CustomerLogin`, `CustomerLoginDetail`, `CustomerConsent`, `CustomerIncome`, `CustomerIdentity`, `CustomerAddress`, `customerBank`, `CustomerCibilStatusDetail`, `CibilCommunicationLog`, `CIBILInfo`, `CanariFi`, `CustomerDocument`, `Automatedverificationqueue`, `CustomerVKYCQueue`, `AadhaarAPIEsign`, `RazorpayTransaction`, `CashFreeMandate`, `IMPSRequest`, `KotakPaymentTransaction`, `MITCPreviewLog`, `VcipAuditLogDetails`, `loan`; then with `LoanID` from `loan`: `LoanDocument`, `LoanSchedule`, `LoanTransaction`, `LoanComponents`, `OpensQueueVerification`. **If the run stops early, the later tables show `Record not inserted` or ERROR; that is expected, not a bug.**

## 9. Reporting, video, Slack

- **Excel (`ExcelReport`/`ReportCollector`)**: one workbook per run; each `tc.stage("...")` call records a finished stage ("REPORT: stage done - ..." in the console). Written by `ReportListener` at the end.
- **Video:** Playwright recording of the customer browser, finalized only after the context closes ("VIDEO: saved ...").
- **Slack:** after the report is written, a summary is posted and the xlsx, the video and failure screenshots are uploaded into the thread ("SLACK: uploaded ..."). A Slack problem must never fail or hang the tests. The message text is masked; the uploaded files are not (user decision, 2026-12-23).

## 10. APIs

| API | Details |
|---|---|
| EBV `POST /api/EBV/SaveEBVReport` | Header `AccessToken` = raw token from `.env`; JSON body; success returns `1` (200). `401 "Invalid Token"` means wrong header name/format or wrong token. |
| Kotak `POST /api/KotakCollectCalback/Post` | No token. Body from the JSON payload file. Expect 200. |

## 11. Known issues and lessons learned (do not repeat)

1. **EBV 401 "Invalid Token":** the token was valid; the API wants header `AccessToken` (raw), not `Authorization: Bearer`. Fixed in `EbvPage`. A 401 should fail the run loudly; only other EBV failures use the fallback.
2. **Zoop "Sign now":** needs scroll to bottom + a real click. The old script-click fallback reported "clicked" but never opened the popup ("Proceed button did not appear").
3. **DB `Login failed for user '...'`:** credentials rejected (changed, expired, locked, or the PowerShell session variables are missing/wrong). Verify with SSMS and `"passwordLength=" + $env:DB_PASSWORD.Length`. Not a code bug.
4. **PC sleep during a run:** shows as `net::ERR_NETWORK_IO_SUSPENDED`, a one-hour gap in console timestamps and Lendez "Session Expired". Fix with `powercfg /change standby-timeout-ac 0` (and hibernate/monitor).
5. **`KotakPaymentTransaction` row never appears (90 s):** payment request not created or the Kotak id still empty; look at the screenshot/video after "Verify and Pay" and query the table.
6. **CIBIL popup timing:** 26 s once, >60 s another time; set `CIBIL_POLL_MAX_SECONDS=120`.
7. **Checkboxes on the account page:** warnings "Checkbox 2..8 could not be ticked" appear but the flow still passes (logged only).
8. **Windows PowerShell:** `2>&1` with Maven prints a red `NativeCommandError`, harmless; use the `cmd /c '... > run.log 2>&1'` form. Do not type `<placeholders>` in commands.
9. **Back up before overwriting files** (a pasted file once replaced the real `EsignPage.java`; it was recovered). Commit to git first.
10. **Product page:** duplicate `#ILChooseloan` (see section 7).
11. **Pending Status radio:** never click by id (see section 7).
12. **EBV accepted but the page does not move on (testcase2, 2026-12-23):** the API returned 200 and `CanariFiStatus` became 80, but the **OneMoney popup** (asks for a real OTP) stayed open over `DocumentDetails`. Do not close it with X (that counts as a cancel): once the status is 80, **log out and log in again** and the application opens the product selection by itself (user decision). `EbvPage` does this with `CustomerSession.logoutAndRelogin`. **Not yet proven in a real run**. When it still gets stuck it prints `EBV TAB`, `EBV POPUP`, `EBV IFRAME` and `EBV BUTTONS` lines and saves `target\ebv-no-product-page.png`.

13. **OPEN: MITC Proceed does nothing on testcase2 (2026-12-23 17:17):** after the EBV logout/login and product selection, the page stayed on `ShowMITCPreviewPageForPWA` for over 60 s (seen in the video), so `#videoKYCbtn` never appeared. EBV, the new login and the CKYC update passed. `EsignPage.acceptTerms()` now checks that the page is left, scrolls down and retries once, then fails with `MITC SEEN` / `MITC PAGE END` lines and `target\mitc-stuck.png`.

14. **CKYC must be updated before MITC Proceed (testcase2, 2026-12-23):** with the CKYC row not yet updated, Proceed on the terms page went to `CustomerHome/CKYCOTPForPWA` (then DigiLocker). The order is now product selection -> CKYC update -> MITC (user decision). Not yet proven in a real run.

## 12. Rules for Claude working in this repo

- Read the real file before editing; **make the smallest possible change**; keep existing behavior unless asked.
- Java 17, no new dependencies unless needed; match the existing style (`System.out.println("PREFIX: ...")` logging, helper methods, waits via polling).
- **Never** print, log, store or commit secrets (tokens, passwords, OTPs, PAN, account numbers, full mobile numbers). **Never generate the EBV token in code.**
- Do not use script/JS clicks for the Zoop viewer. Prefer real clicks; use forced or JS clicks only as a last resort and log it.
- Do not register a second Playwright dialog handler (the "Task completed." alert is already accepted elsewhere).
- After changes run `mvn clean test-compile`; for flows give the exact PowerShell command to run and say which log lines prove success.
- Slack/reporting code must never make a test fail.

## 13. Open work and unknowns

**Done on 2026-12-23 (compiled, not yet proven in a real run)**
- testcase2 wired in `LoginTest.runFlow`: EBV -> product -> CKYC update -> MITC -> extended Video KYC -> e-sign (`productAndTermsDone = true`) -> E-Mandate -> VCIP -> Opens -> Check Status -> payment.
- `VideoKyc.complete(page, customerId, boolean extended)` calls `VideoKycExtended` after Join.
- `EsignPage.acceptTerms()` and the `completeEsign(..., boolean productAndTermsDone)` overload.

**Open work**
1. Confirm in a real run that the logout and new login after status 80 open the product page (section 11, item 12).
2. Confirm that a `CustomerCKYCData` row exists on the paperless path: `simulateCkycForPan` waits 30 s for it and then fails, and testcase1 only calls it after the PAN upload.
3. Decide/document what the documents page shows when EBV fails (upload fields not displayed; documents are then inserted from the backend) and how the customer reaches Video KYC from there.
4. Investigate the `KotakPaymentTransaction` 90-second timeout.
5. Optional: re-login and retry in Video KYC when the agent page says "Session Expired".
6. Planned: checks for the agent action queue in Lendez; payment screenshots/API after the payment page.
7. Extra test cases proposed: invalid mobile, wrong OTP, terms unchecked, existing customer, VKYC rejection, e-sign abandoned, mandate failure, wrong Kotak reference.

**Not yet reviewed against this KT (verify first):** `RazorpayMandate`, `VcipAudit`, `OpensQueue`, `MandateCheckStatus`, `RepaymentPage`, `VerificationQueue`, `CustomerSession`, `PlaywrightFactory`.

## 14. Glossary

**EBV**: electronic bank verification (paperless income/bank check). **CanariFi**: EBV vendor data/status table. **MITC**: Most Important Terms & Conditions. **KFS**: Key Facts Statement. **CKYC**: central KYC. **VKYC / VCIP**: Video KYC / Video Customer Identification Process. **Lendez**: the back-office admin portal. **Zoop / NSDL**: e-sign provider / Aadhaar e-sign portal. **Razorpay**: e-mandate provider. **Kotak**: collect/UPI payment provider.
