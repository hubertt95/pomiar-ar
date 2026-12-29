# Pacek Pomiar AR – aplikacja Android (ARCore)

Natywna wersja części AR: narożniki → wysokość → elementy, z pełną detekcją ścian (płaszczyzny pionowe ARCore) i mapą głębi.
Po zakończeniu pomiaru apka otwiera rzut w aplikacji webowej (https://pacek-furniture-pomiar-ar.netlify.app) przez link `#import=…`,
gdzie wpisuje się wymiary z miarki i robi DXF/raport.

- `app/src/main/java/pl/pacek/pomiarar/Measure.kt` – silnik pomiaru (czysty Kotlin, testy JVM w `app/src/test`).
- `ArActivity.kt` – ARCore/SceneView: hit-testy, głębia, rysunek 2D (`OverlayView.kt`).
- Budowanie: GitHub Actions (`.github/workflows/android.yml`) → APK w Releases. Klucz `keystore/pacek.jks` służy tylko do instalacji ręcznej.
