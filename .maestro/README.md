# Maestro flows (native home, Android TV)

Remote-key flows for the native home on an Android TV emulator or box. Written 11 Dec 2026.

| Flow | What it checks |
|---|---|
| `01_smoke_test.yaml` | From clean app data: the home opens, the clock and the Dock render, Up/Down do not break it |
| `02_core_flows.yaml` | Native settings from the gear (Look, clock toggle, Top buttons, This TV, Back out), the sleep menu (B1), More apps |
| `03_edge_cases.yaml` | Back on the home, opening/closing the settings 8×, leaving from deep inside, list ends, Hebrew and back |
| `04_exploratory_monkey.yaml` | 300 remote keys in a loop, then the home must still be there |

## Run (Windows)

```
set MAESTRO_CLI_NO_ANALYTICS=1
set MAESTRO_CLI_ANALYSIS_NOTIFICATION_DISABLED=true
set JAVA_TOOL_OPTIONS=-Dfile.encoding=UTF-8
maestro --device emulator-5554 test . --format junit --output maestro_report.xml
```

`JAVA_TOOL_OPTIONS` is needed for the Hebrew in `03`; without it Maestro reads the file in the Windows code page.

## Things that are not what they look like

- **No `pressKey: Home`.** While Maestro is connected, Android suspends accessibility services, including the Home
  button watch (`FireWatch`), so Home lands on Google's home. The flows use `launchApp` instead; Home itself is covered
  by `WebScreensTest.gearOpensNativeSettings` (a real Home intent).
- **Clearing app data unbinds FireWatch for ~25 s**, and Android may ask for the TV listings permission:
  `subflows/start_clean.yaml` handles the prompt and the first-run card in whatever order they come.
- **"Settings is visible" says nothing about focus:** unfocused Dock labels are transparent but still in the hierarchy,
  and the settings panel draws its own highlight. Moves are counted (`subflows/to_gear.yaml`, the language rows in `03`).
- **More than one device?** Always pass `--device`; a phone with wireless debugging may be connected too.
