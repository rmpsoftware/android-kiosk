# Kiosk

On-Board Kiosk opens a configured URL in a full-screen Android WebView. Tap the floating button and enter the PIN to open the app settings. Relution manages the device kiosk mode, launch after reboot, and app updates.
Inspired by [mrugacz95/kiosk](https://github.com/mrugacz95/kiosk)

## Article

[HOW TO TURN YOUR ANDROID APPLICATION INTO A KIOSK](https://snow.dog/blog/kiosk-mode-android/)

## Presentation

[COSU, czyli jak zamienić Androida w kiosk](https://drive.google.com/file/d/1uAX11bXR8aC-sg5VlybGaHo0vmuIw93l/view?usp=sharing)

## Deployment with Relution

1. Enroll a pilot device as a fully managed Android Enterprise device. On first enrollment, follow the factory-reset procedure and record the app configuration securely beforehand so it can be entered again. [Relution enrollment](https://hub.relution.io/docs/android-enterprise/enrollment/fully-managed-device/)
2. Distribute `software.rmp.kiosk` through your Relution app policy. To open the app automatically after reboot, assign it as the custom kiosk launcher. Managed Google Play supports selecting the app as the kiosk launcher directly. For a native APK uploaded to the Relution App Store, check the available launcher assignment in your Relution version. The custom launcher picker lists store apps and offers manual package entry. [App distribution](https://hub.relution.io/docs/android-enterprise/policies/manage-apps/) · [Kiosk launcher](https://hub.relution.io/docs/android-enterprise/policies/kiosk/#alternativen-launcher-verwenden)
3. On first launch, enter the URL, PIN and any required backend and printer settings. Select **Open URL** to save. On later launches, the app opens the configured page directly. For QR scanning, grant the app camera access in the policy where available.

Configure device restrictions, screen behavior and system update windows in Relution. Publish app updates through Relution. An in-place update preserves local settings when the build uses the same application ID, the signing certificate accepted by the installed version, and a higher `versionCode`. The current Gradle release build uses the debug signing configuration, so verify the built APK's certificate against the deployed version before rollout. [Android app updates](https://developer.android.com/google/play/app-updates)

On the pilot device, verify launch after reboot, update over the installed version, PIN access, QR scanning, printing, and the daily page reload. Android can delay the reload on devices where exact alarms are unavailable.

## Advanced configuration and printing function

- allowed origin: the matching bare HTTPS origin, without a path
- kiosk token and location: for authorization against the backend 
- printer host and port: the PDF-capable printer, normally port `9100`

In normal mode the WebView rejects certificate errors and top-level navigation
outside the configured origin. JavaScript can only pass a print-job UUID to the
native printer bridge; the app downloads the PDF from the configured backend and
validates its content type, signature and size before sending it to the configured
printer. In Unsafe mode relaxes WebView TLS/origin checks but disables the native
bridge completely.

The app requests camera permission for QR scanning. A real device and printer are
required to accept camera selection, offline/timeout behavior and raw-PDF printing.

## Screenshots

![screen01](https://user-images.githubusercontent.com/29949267/193298639-4faa5671-54b1-4abc-a025-56c487401ca8.png)
![screen02](https://user-images.githubusercontent.com/29949267/193298776-ab5d60af-e82f-4dfc-b09e-7dea18a66c72.png)
![screen03](https://user-images.githubusercontent.com/29949267/193298825-58ab131d-12c2-4450-9a5a-80c5ff148748.png)
![screen04](https://user-images.githubusercontent.com/29949267/193298859-15bbe6bf-0f97-4007-8ba7-3938815b9edf.png)
