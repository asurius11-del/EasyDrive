# OSM-Stationsdaten Deutschland

Dieser öffentliche Datenbestand enthält Tankstellen, Ladeanlagen und Rastplätze aus dem [Geofabrik-Deutschland-Auszug](https://download.geofabrik.de/europe/germany.html).

© OpenStreetMap-Mitwirkende. Datenlizenz [ODbL 1.0](https://www.openstreetmap.org/copyright). Die vollständigen abgeleiteten Daten sind als maschinenlesbare JSON-Dateien im Release-Archiv öffentlich verfügbar. Die Datenaufbereitung ist mit dem mitgelieferten Java-Extraktor nachvollziehbar.

Jeder Release enthält `manifest.json` mit Quelldatum, Dateigröße und SHA-256 sowie `stations.zip` mit den drei Datenkategorien. Die aktuelle Version ist unter `releases/latest/download/` erreichbar. Der reguläre App-Quellcode gehört nicht zu diesem Datenrepository.

## Automatische Erneuerung

Der Workflow lädt einmal wöchentlich den Deutschland-Auszug mit Prüfsumme, extrahiert die drei Kategorien und veröffentlicht einen geprüften Datenstand. Er verwendet ausschließlich kostenlose Standard-Runner in diesem öffentlichen Repository.
