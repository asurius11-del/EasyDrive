# OSM-Stationsdaten Deutschland

Dieser öffentliche Datenbestand enthält Tankstellen, Ladeanlagen und Rastplätze aus dem [Geofabrik-Deutschland-Auszug](https://download.geofabrik.de/europe/germany.html).

© OpenStreetMap-Mitwirkende. Datenlizenz [ODbL 1.0](https://www.openstreetmap.org/copyright). Die vollständigen abgeleiteten Daten sind als maschinenlesbare JSON-Dateien im Release-Archiv öffentlich verfügbar. Die Datenaufbereitung ist mit dem mitgelieferten Java-Extraktor nachvollziehbar.

Jeder Release enthält `manifest.json` mit Quelldatum, Dateigröße und SHA-256 sowie `stations.zip` mit den drei Datenkategorien. Die aktuelle Version ist unter `releases/latest/download/` erreichbar. Der reguläre App-Quellcode gehört nicht zu diesem Datenrepository.

## Automatische Erneuerung

Der Workflow lädt einmal wöchentlich den Deutschland-Auszug mit Prüfsumme, extrahiert die drei Kategorien und veröffentlicht einen geprüften Datenstand. Er verwendet ausschließlich kostenlose Standard-Runner in diesem öffentlichen Repository.

Der Workflow lädt im selben Lauf den regionalen Detmold-Auszug, prüft die Prüfsumme und erzeugt mit `BuildOsmRoadComfort.java` den Straßenkomfortbestand `roads-detmold.zip`. Die Manifest-Erweiterung `roadComfort` enthält dessen Datum, Größe und SHA-256. Die App verwendet ältere Stations-Releases weiterhin und lädt den Straßenbestand nach Veröffentlichung eines passenden Manifests im WLAN herunter. Der regionale Straßenkatalog enthält keine Nutzer- oder Fahrtdaten.

Für EasyDriving ab 0.14 erzeugt derselbe kostenlose Standard-Runner zusätzlich `roads-detmold-v2.zip` mit gemessenen/geschätzten Breiten in Zentimetern, Einbahnstraßenmerkmal und Straßenklasse. Der Manifest-Eintrag `roadComfortV2` enthält Datum, Größe und SHA-256. Das bisherige Paket bleibt für ältere App-Versionen erhalten. Bei der erstmaligen Umstellung am selben Quelldatum kann ein zusätzlicher Release mit dem Suffix `-v2` entstehen.

Die deutschlandweite Erweiterung für 0.14 erzeugt aus dem bereits geladenen Deutschland-PBF zusätzlich regionale V2-ZIPs in einem 0,5°-Raster. `road-regions.json` enthält Paketnamen, Größen, Datum und SHA-256; `manifest.json` referenziert den geprüften Index über `roadRegions`. Die Daten werden als normale Release-Assets (kein Git LFS) veröffentlicht. Das Release-Suffix `-v3` erlaubt die Umstellung auch am selben Quelldatum. Die App lädt benötigte Pakete im ungetakteten WLAN, nutzt vorhandene Pakete offline und aktualisiert gespeicherte Regionen wöchentlich. Der kostenfreie Standard-Runner und der bisherige Zeitplan bleiben bestehen.
