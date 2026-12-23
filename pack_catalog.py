"""Package the three Germany extracts for a public, versioned data release."""
import argparse
import hashlib
import json
import shutil
import zipfile
import re
from datetime import date
from pathlib import Path


def package_road_regions(source, output, source_date, minimum_regions=100):
    packages = {}
    tiles = 0
    for path in sorted(source.glob("roads-r*.zip")):
        match = re.fullmatch(r"roads-(r(\d{2,3})_(\d{2}))\.zip", path.name)
        assert match, path.name
        region, row, col = match.groups()
        with zipfile.ZipFile(path) as archive:
            fields = archive.read("catalog.txt").decode("utf-8").splitlines()
            assert fields[:3] == ["2", region, source_date.isoformat()]
            entries = [item for item in archive.infolist() if item.filename.startswith("tiles/")]
            assert 0 < len(entries) <= 2500
            assert archive.testzip() is None
            for entry in entries:
                coordinates = re.fullmatch(r"tiles/(\d+)_(\d+)\.bin", entry.filename)
                assert coordinates and 0 < entry.file_size <= 2 * 1024 * 1024 and entry.file_size % 20 == 0
                y, x = map(int, coordinates.groups())
                assert y // 50 == int(row) and x // 50 == int(col)
            tiles += len(entries)
        content = path.read_bytes()
        assert 0 < len(content) <= 64 * 1024 * 1024
        packages[region] = {"size": len(content), "sha256": hashlib.sha256(content).hexdigest()}
        shutil.copyfile(path, output / path.name)
    assert len(packages) >= minimum_regions, f"Only {len(packages)} regional packages"
    if minimum_regions >= 100:
        assert tiles > 250_000, f"Only {tiles} Germany road tiles"
        assert all(any(name.startswith(f"r{latitude}_") for name in packages) for latitude in (94, 100, 110))
    data = {"schema": 2, "region": "germany", "sourceDate": source_date.isoformat(),
            "releaseTag": f"stations-{source_date.isoformat()}-v3", "cellTiles": 50, "packages": packages}
    encoded = json.dumps(data, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    (output / "road-regions.json").write_bytes(encoded)
    print(f"Germany road catalog: {len(packages)} packages, {tiles} tiles, {sum(p['size'] for p in packages.values()):,} bytes")
    return {"sourceDate": source_date.isoformat(), "size": len(encoded), "sha256": hashlib.sha256(encoded).hexdigest()}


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
    if (args.input / "regions").is_dir():
        manifest["roadRegions"] = package_road_regions(args.input / "regions", args.output, source_date)
    (args.output / "manifest.json").write_text(json.dumps(manifest, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"{source_date}: {len(content):,} bytes, SHA-256 {manifest['sha256']}")


if __name__ == "__main__":
    main()
