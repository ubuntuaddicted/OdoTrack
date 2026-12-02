# OdoTrack

Android companion for [OdoDash](https://github.com/ubuntuaddicted/OdoDash): logs every drive
in your own car automatically, sorts it into business, personal or commute, and keeps the
odometer honest with real readings at each fill-up.

## How it works

- **Detection:** Android's activity recognition reports getting into and out of a vehicle.
  GPS runs only during the drive, in a foreground service with a "Recording trip" notification.
- **Rules** (`core/TripClassifier.kt`, unit-tested), in order:
  1. Under 0.3 mi: ignored.
  2. Phone on another car's Bluetooth (not yours): not your car, **not logged**. Cars whose
     stereo doesn't identify as a car can be added under "Other cars' Bluetooth" so this still works.
  3. Home ↔ work: **commute**.
  4. No car Bluetooth at all, weekday 7:30 to 16:00, not touching home, and you haven't ticked
     "Off work for the rest of today": probably a work vehicle, so the notification asks
     **Work vehicle / Business / Personal**. On your own car's Bluetooth this rule is skipped,
     so half days and daytime client calls are logged normally.
  5. Ends near a calendar appointment's address around its time: **business**, titled with the event.
  6. The drive back from that appointment to home or work: **business**.
  7. Anything else: a notification asks Business / Personal. No answer within a day → personal
     (except "whose car?" trips, which wait for you).
- **Where did you go?** Tap a trip notification, or "Where did I go?" / "Add place" in the app, to
  record the place (`ui/PlacePickerActivity.kt`, `core/Places.kt`): places you recorded near this
  spot before come first, then named places within about 150 m from OpenStreetMap, closest first,
  or type a name. This only records **where** you went; business or personal is always its own
  answer (the picker asks it too when the trip is still open). The place is remembered, so a later
  trip ending within ~75 m of it gets the name filled in automatically (you can change it).
- **Which car:** pick your car once under "My car's Bluetooth". The app notes car Bluetooth
  connects and disconnects (`tracking/CarBluetoothReceiver.kt`, `core/CarDetector.kt`); your car
  connected at any point during a drive makes it yours.
- **Wrong answer:** any recent trip can be changed to Business, Personal or Commute; the change goes to
  OdoDash at the next sync.
- **Not my car:** any recent trip has a "Not my car, delete it" button. It deletes the trip on the
  phone and in OdoDash, and takes its miles back off the odometer chain up to the next fill-up.
- **Odometer:** each trip is chained from the last known odometer using GPS miles. A fill-up is a
  real reading; the trips since the previous fill-up are scaled to match it
  (`core/OdometerReconciler.kt`). If GPS and the odometer disagree by more than 15–20%,
  the trips are left alone and the app tells you driving was missed.
- **Sync:** trips go to `POST /api/v1/vehicles/<id>/trips` (with `start_time`, `end_time`,
  `gps_distance` from the OdoDash fork) and fill-ups to `/fuel`. OdoDash is only reachable
  at home or over WireGuard, so sync retries until it gets through.

Calendar addresses are geocoded on the phone; only the event title is sent, as the trip description.
Trip start and end are sent to OdoDash as "place name — street address (coordinates)": the name
if you recorded one, the address from the phone's geocoder, and the coordinates kept for the record. The nearby-business lookup sends only the parking spot's coordinates
to OpenStreetMap's public Overpass API (no account or key).

## Building

GitHub Actions builds the APK on every push (Actions → Build → artifact `OdoTrack-apk`).
Tag `vX.Y.Z` to publish it under Releases.

To sign builds with a fixed key so updates install over each other, add repo secrets
`ODOTRACK_KEYSTORE_B64`, `ODOTRACK_KEYSTORE_PASSWORD`, `ODOTRACK_KEY_ALIAS`, `ODOTRACK_KEY_PASSWORD`.

## Setup on the phone

1. Install the APK, open OdoTrack.
2. Enter the server URL and an OdoDash API key (OdoDash → Settings → API) and connect.
3. Set home and work by tapping the buttons while you're there.
4. Grant permissions, including location **Allow all the time**, then turn on recording.
5. At each fill-up, enter the odometer in the app.

## License

MIT, see [LICENSE](LICENSE).
