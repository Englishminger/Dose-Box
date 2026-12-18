# Dose Box

A private Android app for tablet reminders, stock tracking and appointments.
Everything is stored on the phone only. Nothing is sent anywhere.

- Reminders at each dose time, with **Taken** and **Snooze** buttons
- Stock counts that go down as you take doses, with reorder warnings
- Appointments, added automatically to the phone's calendar (syncs to Google Calendar)
- PIN lock
- CSV export/import for backups (opens in Google Sheets)

## Install
Open the latest release on your phone, download `Dose-Box.apk`, and install it
(allow "install unknown apps" for your browser when asked).

Each push to `main` builds a new APK with GitHub Actions. Builds are signed with the
same key, so new versions install over old ones and keep your data.

## CSV format
`type,name,strength,form,times,amounts,frequency,days,every,start,stock,pack_size,reorder_days,notes,date,time,duration,place,event_id`

- `type`: `tablet`, `appointment` or `taken`
- `times` / `amounts`: separated by `|`, e.g. `08:00|18:00` and `1|1`
- `frequency`: `daily`, `weekly` (with `days` like `Mon|Thu`) or `interval` (with `every` and `start`)
