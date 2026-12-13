# Live tiles (contract, spec 1)

A way for an app to put **live content and working buttons** on this launcher's Home screen without the system widget
service. It works on devices where binding widgets is blocked or missing, because the launcher itself draws the
tile: the app sends it `RemoteViews`, the same parcelable widgets use.

If you can write a widget's `RemoteViews`, you can write a live tile.

![Preview](../screenshots/preview2.png)

## 1. Declare a tile (provider app)

A manifest `<receiver>` per tile, exported, with the discovery action and a pointer to a small XML file:

```xml
<receiver android:name=".ClockTile" android:exported="true">
    <intent-filter>
        <action android:name="dev.throwarray.tvlauncher.action.LIVE_TILE" />
    </intent-filter>
    <meta-data android:name="dev.throwarray.tvlauncher.tile" android:resource="@xml/clock_tile" />
</receiver>
```

`res/xml/clock_tile.xml` (plain attributes, no namespace, no resource references):

```xml
<live-tile spec="1" label="Clock" description="Live clock and date" cols="2" rows="1" />
```

| attribute | rule |
|---|---|
| `spec` | must be `1` |
| `label` | 1-24 chars from `A-Z a-z 0-9 space . & + ' -`, no leading/trailing space |
| `description` | optional, up to 48 chars, same set |
| `cols`, `rows` | default size in grid cells, 1-6 (the owner can resize) |

At most 16 attributes, depth 2, 64 XML events. Anything invalid is ignored (and logged under tag `LiveTiles`).

## 2. Attach (launcher -> provider)

When a tile is shown, the launcher sends your receiver an explicit broadcast:

`action dev.throwarray.tvlauncher.action.TILE_ATTACH`, extras:

| extra | type | meaning |
|---|---|---|
| `reply` | `PendingIntent` | the only way to talk back; keep it |
| `width_dp`, `height_dp` | int | the tile's current size (so you can pick a layout) |
| `cols`, `rows` | int | the tile's declared default size |

The launcher re-sends ATTACH whenever Home comes back to the front, the tile is resized, or you ask (section 4).
A provider process can die at any time and lose `reply`; that's expected.

## 3. Push (provider -> launcher)

Build `RemoteViews` exactly like a widget and fire the reply:

```java
reply.send(context, 0, new Intent().putExtra("views", remoteViews));
```

* Only the app that received `reply` can fire it, so a push is authentic by construction (no sender check needed).
* Push again whenever the content changes. The launcher updates in place when the layout id is unchanged
  (focus is kept), otherwise it re-inflates.
* Buttons are normal `setOnClickPendingIntent` PendingIntents (activity or broadcast). A broadcast PendingIntent to
  your own receiver is how a tap runs your code (a counter, a toggle, "next track") and then pushes a fresh view.
* Keep pushes small: they cross Binder (about 1 MB limit). No large bitmaps.
* Allowed views are the same as widgets (`@RemoteView` classes: TextView, TextClock, Button, ImageView,
  LinearLayout, FrameLayout, ProgressBar, ...). Collections/adapters are not supported.
* `TextClock`/`AnalogClock` tick by themselves, so a clock needs no pushes.

## 4. Re-attach

If a tap restarts your process and you no longer hold `reply`, ask for a new one:

```java
context.sendBroadcast(new Intent("dev.throwarray.tvlauncher.action.TILE_REQUEST_ATTACH")
        .setPackage("dev.throwarray.tvlauncher")
        .putExtra("component", new ComponentName(context, MyTile.class).flattenToString()));
```

(`sample/.../LiveTile.java` does this for you.) Requests are rate limited.

## 5. Consent and trust

* Nothing is shown unless the owner adds the tile from **Launcher menu > Add widget** and approves the app.
* The approval is remembered against the app's **signing certificate** (SHA-256). If the app later turns up signed
  with a different key, the tile stops drawing and asks again. This protects against a different app taking over
  an approved package name (for example after an uninstall and a sideload). It has nothing to do with shortcuts.
* The launcher never runs provider code. It inflates your layout from your package's resources and calls the
  PendingIntents you supplied when the owner presses a button; a tile can only act as itself.
* Owner can revoke from the tile's menu ("Revoke permission") or remove the tile.

## 6. What the owner gets

Same controls as a widget: resize in cells, content scale, background colour, reorder, move between sections.
On a remote, OK on a tile with no buttons opens its app; with one button it presses it; with several it enters
"controls mode" (arrows move between buttons, OK presses, Back leaves). Hold OK for the tile menu.

## 7. Limits

* Content is what `RemoteViews` can express: no arbitrary custom views, no animation beyond what those views do
  themselves.
* The latest pushed view is kept in memory only; after the launcher restarts a tile shows "Waiting…" until the
  provider answers the next ATTACH.
* Existing third-party widgets can't be used unchanged: their `AppWidgetProvider` talks to the system widget
  service, which this launcher can't intercept. A widget author can add live-tile support by also calling the push
  with the same `RemoteViews` they already build.
