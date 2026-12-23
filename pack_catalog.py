"""Package the three Germany extracts for a public, versioned data release."""
import argparse
import hashlib
import json
import shutil
import zipfile
from datetime import date
from pathlib import Path


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("input", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    files = {}
    source_dates = set()
    for kind, minimum in (("fuel", 1000), ("charge", 1000), ("rest", 100)):
        file = args.input / f"germany-{kind}.json"
        data = json.loads(file.read_text(encoding="utf-8"))
        assert data["schema"] == 1 and data["kind"] == kind
        assert len(data["elements"]) >= minimum
        assert len(file.read_bytes()) <= 24 * 1024 * 1024
        assert data["license"] == "https://www.openstreetmap.org/copyright"
        source_dates.add(date.fromisoformat(data["sourceDate"]))
        files[file.name] = file
    assert len(source_dates) == 1
    source_date = source_dates.pop()
    assert source_date <= date.today()
    metadata = {"schema": 1, "region": "germany", "sourceDate": source_date.isoformat(),
                "attribution": "© OpenStreetMap-Mitwirkende, ODbL 1.0",
                "license": "https://www.openstreetmap.org/copyright"}
    args.output.mkdir(parents=True, exist_ok=True)
    archive = args.output / "stations.zip"
    with zipfile.ZipFile(archive, "w", zipfile.ZIP_DEFLATED, compresslevel=6) as output:
        output.writestr("catalog.json", json.dumps(metadata, ensure_ascii=False))
        for name, file in files.items():
            output.write(file, name)
    content = archive.read_bytes()
    assert len(content) <= 16 * 1024 * 1024
    manifest = {**metadata, "size": len(content), "sha256": hashlib.sha256(content).hexdigest()}
    for version, filename, field in ((1, "roads-detmold.zip", "roadComfort"),
                                     (2, "roads-detmold-v2.zip", "roadComfortV2")):
        roads = args.input / filename
        if not roads.exists():
            continue
        with zipfile.ZipFile(roads) as road_zip:
            fields = road_zip.read("catalog.txt").decode("utf-8").splitlines()
            assert fields[:2] == [str(version), "detmold"]
            road_date = date.fromisoformat(fields[2])
            assert road_date <= date.today()
            assert len([item for item in road_zip.infolist() if item.filename.startswith("tiles/")]) >= 1000
            assert road_zip.testzip() is None
        road_bytes = roads.read_bytes()
        assert 0 < len(road_bytes) <= 64 * 1024 * 1024
        manifest[field] = {"sourceDate": road_date.isoformat(), "region": "detmold", "size": len(road_bytes),
                                   "sha256": hashlib.sha256(road_bytes).hexdigest()}
        shutil.copyfile(roads, args.output / filename)
    (args.output / "manifest.json").write_text(json.dumps(manifest, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"{source_date}: {len(content):,} bytes, SHA-256 {manifest['sha256']}")


if __name__ == "__main__":
    main()
