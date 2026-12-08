# Expense Tracker with Category Filter (Java)

Single-page expense tracker. Java 21 backend using only the JDK (`com.sun.net.httpserver`), JSON-file storage, plain HTML/JS frontend. **No Maven/Gradle, no dependencies to download.**

## Requirements
JDK 17 or newer (developed and tested on OpenJDK 21). Check with `java -version` and `javac -version`.

## Install & run
Run all commands from the project root.

```bash
git clone <this-repo-url>
cd expense-tracker-java
mkdir -p out
javac -d out src/*.java
java -cp out ExpenseServer
```
Open http://127.0.0.1:8000.

Data is saved to `expenses.json` in the folder you start the server from (created on first add; survives restarts). Optional env vars: `PORT` (default 8000), `EXPENSE_DATA` (data file path).

Windows PowerShell: use `mkdir out` then `javac -d out (Get-ChildItem src\*.java)`.

## Run the tests
```bash
javac -d out src/*.java test/ApiTest.java
java -cp out ApiTest
```
Prints `ok`/`FAIL` per check and `ALL PASSED`. Exit code 1 on any failure.

## API
| Method | Route | Purpose |
|---|---|---|
| GET | `/api/expenses?category=All\|Food\|Travel\|Other` | List expenses + `total` of the listed rows (2 decimals) |
| POST | `/api/expenses` | Create `{title, amount, category, date}`; 201, or 400 `{error}` |
| DELETE | `/api/expenses/<id>` | Delete; 404 if unknown |

## Validation (server-side)
- Title: required, non-blank, max 100 characters.
- Amount: > 0, at most 2 decimal places, max 10,000,000. Held as integer paise, so totals have no floating-point error.
- Category: Food, Travel or Other.
- Date: `YYYY-MM-DD` and a real calendar date (2026-02-30 is rejected).
- Id: auto-incrementing, never reused (`nextId` is saved in the file).

## Test data for the acceptance checks
Lunch / 100 / Food, Bus / 50 / Travel, Dinner / 150 / Food (any valid date, e.g. 2026-12-08). Then try amount `-10`.

## Evidence (actual results)
- Automated: [`docs/test-output.txt`](docs/test-output.txt): 37 checks, ALL PASSED (acceptance checks, restart persistence, 16 invalid inputs, malformed JSON, decimals, unique ids, 404).
- Manual run of the real server via curl: [`docs/manual-run-output.txt`](docs/manual-run-output.txt)

| Check | Expected | Actual |
|---|---|---|
| Add Lunch 100 Food, Bus 50 Travel, Dinner 150 Food: All total | 300.00 | 300.00 |
| Food total | 250.00 | 250.00 |
| Delete Lunch: Food total | 150.00 | 150.00 |
| Switch to All | 200.00 | 200.00 |
| Amount -10 | error, total unchanged | 400 error, total 200.00 |
| Restart server | data persists | 200.00 after restart |

Browser UI screenshots: `docs/screenshots/` (see below).

## Known limitations
- The backend and API are verified by automated tests and curl. The browser UI has no automated tests and is verified only by the screenshots.
- Storage is a single JSON file rewritten on every change. That suits a single-user, local app, not heavy or concurrent use.
- If `expenses.json` is hand-edited into invalid JSON, the server refuses to start.
- No authentication, editing, budgets, charts or deployment (out of scope).
