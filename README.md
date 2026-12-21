# TV Launcher

A feature rich TV launcher with widget / badge / shortcut support.

Built with Native Java, no WebView, no JS bridge.

![Preview](screenshots/preview.png)

## Build in Termux (Android).

```
pkg install openjdk-17 gradle aapt2
gradle assembleRelease
```

`gradle.properties` points `android.aapt2FromMavenOverride` to aapt2 and sets `-Xmx1g` / 2 workers.

## Live tiles (widgets without the widget service)

Apps can add live content and buttons to Home as RemoteViews, without any system widget binding:
see `docs/live-tiles.md` for the contract and `samples/live-tile-demo`.

Build the demo with `cd samples/live-tile-demo && gradle :app:assembleRelease`.

## Recents
Recent-apps carousel activity with dpad DOWN to force-stops app.
With Shizuku it reads the system's own task list and shows which apps are really running;
without it, it uses a list recorded by the optional accessibility service.

(Launcher menu > Permissions & Shizuku)

## More
- Notification popups / badges need heads-up notification access and permisson to draw over apps; menu grants it via `appops`.
- Appearance > Colours: accent, tile highlight, menu, text and default tile colour, each Auto (derived from the background) or hand-picked.
- Folders: Tile menu > "Move to folder…".
- Customizable status-bar header tiles and widgets.

## Widgets
The launcher (with Shizuku connected) can grant itself the widget-bind permission;
`appops set <pkg> BIND_APPWIDGET allow`, `pm grant <pkg> android.permission.BIND_APPWIDGET`.

## Notifications / badges
Need notification access: Launcher Menu > "Notification access". 
Badges count non-ongoing notifications per package;
