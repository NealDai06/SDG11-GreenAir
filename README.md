# GreenAir

GreenAir is a Java Swing application for monitoring air quality and recommending public parks.

## Run the executable JAR

Use Java 17 or newer. Double-click `run.cmd`, or run the following command from this project folder.

```powershell
java -jar out/GreenAir.jar
```

On the first launch, the existing demo accounts are created with usernames `resident`, `officer`, and `admin`. Sign in using a username. The application also creates the ten predefined monitoring points and sample park list used by the interface prototypes. Park coordinates are approximate sample data.

Local files are stored in `data/`. Existing user, monitoring point and park files are retained. Air quality readings are fetched from Open-Meteo, saved locally, and reused during temporary API failures.

This `AlertPersistence` copy also saves published alerts to `data/alerts.json` and reloads them
at startup, retaining the original alert IDs and timestamps. The file is created on the first
successful alert save. The existing `greenair.data` property also controls its data directory.
See `ALERT_PERSISTENCE_NOTES.txt` for the change scope and verification results.

## API status and AQI chart

This `+API_Alert&UI_Improve` copy adds a shared status bar below the existing screens.
It describes the last explicit current-reading refresh, rather than continuously probing the API.
Use **Refresh air quality**, **All regions > Refresh readings**, or the officer overview's
**Refresh** button to update it. Saving an active monitoring point also updates it after the
existing air-quality refresh. Report and alert-list refresh buttons do not contact the air-quality API.

- Before a refresh, on the login page, or with no monitoring points to check: grey `Not verified`.
- While refreshing: `Connecting to API…`.
- Green: `Connected to API` and the refresh time.
- Red: `Not connected to API` or `Partially connected to API` and the refresh time.
  When saved readings are used, the same line adds `Using historical records.`
- The detail cards retain each reading's measurement time. A missing reading
  displays `--`; an old reading is labelled as history rather than a new observation.

The resident Air quality page shows US AQI history and forecasts in one chart. Historical/current
segments are solid blue; future segments are dashed blue. Only the latest returned current/historical
reading has a numerical annotation inside the plot. Threshold names and values are in the legend:

| Line | Existing rule represented |
| --- | --- |
| Red dashed | System alert when US AQI **> 100** |
| Teal dashed | General public activity-advice reference, US AQI **>= 151** |
| Purple dashed | Elderly activity-advice reference, US AQI **>= 101** |
| Brown dashed | Children activity-advice reference, US AQI **>= 101** |

The elderly and children lines share the same height and use alternating coloured dashes.
The population lines describe existing advice; they do not introduce new alert triggers.
Times use Asia/Kuala_Lumpur. At smaller window sizes the detail page scrolls vertically to keep
the chart readable while the status bar remains visible.

Forecasts retain the existing 30-minute cache policy. Automatic current-data requests and
forecast requests retain the one-minute failure retry delay. Explicit current-data refreshes
immediately attempt the API again, including after the same point failed while offline.
Forecast retrieval times and explanatory notes are not displayed in the chart.
The footer shows no reading counts. The regions page keeps its controls and data without subscription-purpose notes.

History is now filtered using the monitoring point's current coordinates, including after a restart
when history is queried before any API request. Old-coordinate records remain in the file but are
excluded from the new location's history. No Controller signatures, actual alert/advice rules,
API client, file format, report, account, or monitoring-point management rules were changed.
The two added display classes, `ApiStatusPanel` and `AqiChartPanel`, belong to the class diagram's
UI layer; fetching still goes through the existing Controller -> Service -> Client/Repository links.

## Run in IntelliJ IDEA

Use JDK 17 or newer.

1. Open the project folder in IntelliJ IDEA.
2. In **File > Project Structure > Project**, select JDK 17 or newer as the **Project SDK**.
3. In the Project panel, open `src/GraphicUserInterface/GreenAirApp.java`.
4. Click the green run icon beside `main`, or right-click the file and choose **Run 'GreenAirApp.main()'**.
5. When the login window opens, enter `resident`, `officer`, or `admin` to use a demo account, or register a new resident account.

The application entry point is `GraphicUserInterface.GreenAirApp`. Set the run configuration's **Working directory** to the project root so the application uses the included `data/` folder. An internet connection is needed to refresh live air-quality readings.

## Tests

Open this folder as a regular Java project in IntelliJ IDEA.
In **Project Structure > Modules > Dependencies > + > Library > From Maven**, add:

- `org.junit.jupiter:junit-jupiter:5.10.0`

Keep **Transitive dependencies** selected. JUnit is the only test library needed.
Run a test class using the green arrow beside its class name. To run everything,
right-click `src/test/unitTest` and choose **Run 'All Tests'**.
The test source root is `src/test/unitTest`; the packages match their controller modules.
The suite uses ordinary `@Test` and `@ParameterizedTest` methods.
No Mockito, resources folder, real API request, application data file, or visible UI window is needed.
Tests that read or write files use `@TempDir Path directory`. This is built into JUnit:
it creates a separate temporary directory for each test and removes it afterwards.
There is no directory for you to create or configure, and the application's `data/` is untouched.

The original 30 controller tests and five UI component tests are retained. Including the
assignment checks and alert-persistence tests, this copy has 47 ordinary methods and four
parameterized methods (13 invocations), giving 60 passing regression executions.
Run `.\testing-evidence\run-tests.ps1` to reproduce the full regression and coverage report.

| Module | Tests | Five groups of checks |
| --- | ---: | --- |
| AirQuality | 5 | Current data/cache/refresh/history/alerts; forecast cache/expiry/fallback; coordinate changes and restart; API failure/retry suppression; invalid inputs |
| Recommendation | 5 | Three groups and AQI boundaries; cached advice/invalid requests; AQI/distance/ID ranking; unavailable districts/invalid origins; park file lookup and validation |
| User | 5 | Registration/validation; login/logout/session; profile edit/reload; administrator account management/self-protection; unauthorised access |
| MonitoringPoint | 5 | Create/edit/lookup/duplicates; public districts/centre; activation/deletion; administrator permissions; text/coordinate validation |
| Alert | 5 | Threshold/severity boundaries; resident subscriptions/history; observer delivery/removal; invalid input; alert publication/metadata/repository snapshots |
| Report | 5 | Submit/query/details; mandatory field validation; statuses/verification; file persistence; failed-save rollback |

Tests follow `methodName_scenario_expectedBehaviour` and include `assertEquals`, `assertThrows`,
and `assertAll`. Results appear in IDEA's Run window.
These tests exercise controller behaviour with the real Service and Repository where practical.
Those combinations are module/component integration tests, and file round trips are file integration tests.
The folder name `unitTest` follows the requested layout; it does not make every test a strict unit test.
The five UI component tests cover status colours/source messages, chart rendering/legend,
cached/empty data and background failure recovery without opening a window.
Test-only API replacements are private classes inside the test files.

Whole-production JaCoCo line coverage is 85.65% (2,221 / 2,593 lines), including all 60
JaCoCo-analyzed classes and the GUI; no production packages are excluded. `.\testing-evidence\run-tests.ps1 -DeliberateFailure` runs
one separate failing demonstration: two independent repositories targeting the same file do
not merge each other's writes. The desktop app uses one shared repository per file.
The previous failure about losing alerts on restart has been replaced by passing persistence checks.
The earlier test files in the root `test/` directory are retained separately and are not part of the configured test source root.

## Package structure

Source files live directly under the module folders in `src/`. Each Java package uses its folder name.

| Package | Responsibility |
| --- | --- |
| `AirQualityController` | `AirQualityController`, Open-Meteo readings and history |
| `RecommendationController` | `RecommendationController`, activity advice and park recommendations |
| `AlertController` | `AlertController`, pollution alerts and subscriptions |
| `ReportController` | `ReportController`, resident reports and officer review |
| `UserController` | `UserController`, accounts, login and roles |
| `MonitoringPointController` | `MonitoringPointController`, monitoring point management |
| `GraphicUserInterface` | Java Swing views and navigation |

Use the class diagram for key field names, class names, and method signatures.
