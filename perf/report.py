#!/usr/bin/env python3
"""Generates docs/performance/report-<profile>-<date>.md from the files perf/run.sh collected.

Usage: report.py <out-dir> <report-path>

Reads: env.txt, <scenario>.json (k6 summary export), docker-stats.csv, explain.txt, cleanup.txt,
backend.log. Standard library only. A value that was not measured is written as "not measured",
never as a pass.
"""
import csv
import json
import re
import sys
from pathlib import Path

FIRST_PAGE_TARGET_MS = 200
KEYSET_TARGET_MS = 300
HEAP_TARGET_MB = 512
SCENARIOS = [
    ("cold", "Cold search (miss)"),
    ("stampede", "Concurrent identical cold searches"),
    ("first-page", "First Page on the stored set"),
    ("keyset", "Filtered keyset traversal"),
]


def read_env(out: Path) -> dict:
    env = {}
    path = out / "env.txt"
    if path.exists():
        for line in path.read_text().splitlines():
            key, _, value = line.partition("=")
            env[key] = value
    return env


def read_summary(out: Path, name: str):
    path = out / f"{name}.json"
    if not path.exists():
        return None
    try:
        return json.loads(path.read_text()).get("metrics", {})
    except json.JSONDecodeError:
        return None


def values(metric):
    """k6 exports either {'p(95)': x} or {'values': {'p(95)': x}} depending on the version."""
    if not metric:
        return {}
    return metric.get("values", metric)


def ms(value) -> str:
    return "not measured" if value is None else f"{value:,.1f} ms"


def rate_of(metric):
    """A k6 Rate exports its fraction as 'value' (older and newer versions differ on 'rate')."""
    v = values(metric)
    return v.get("value", v.get("rate"))


def latency(metrics):
    trend = values((metrics or {}).get("search_ms"))
    return {k: trend.get(k) for k in ("med", "p(90)", "p(95)", "p(99)", "max")}, trend


def requests(metrics) -> str:
    count = values((metrics or {}).get("http_reqs")).get("count")
    failed = rate_of((metrics or {}).get("http_req_failed"))
    if count is None:
        return "not measured"
    return f"{int(count)} requests, {0.0 if failed is None else failed * 100:.1f}% failed"


def verdict(measured, target):
    if measured is None:
        return "NOT MEASURED"
    return "PASS" if measured <= target else "FAIL"


def to_mib(text: str) -> float:
    match = re.match(r"\s*([\d.]+)\s*([KMGT]?i?B)", text)
    if not match:
        return 0.0
    number, unit = float(match.group(1)), match.group(2).lower()
    scale = {"b": 1 / 1048576, "kib": 1 / 1024, "kb": 1 / 1000, "mib": 1, "mb": 1, "gib": 1024, "gb": 1000, "tib": 1048576}
    return number * scale.get(unit, 1)


def read_stats(out: Path) -> dict:
    """Peak memory (MiB) and peak and mean CPU (%) per container."""
    path = out / "docker-stats.csv"
    peaks: dict = {}
    if not path.exists():
        return peaks
    with path.open() as handle:
        for row in csv.DictReader(handle):
            try:
                name = row["container"]
                used = to_mib(row["mem_usage"].split("/")[0])
                cpu = float(row["cpu_percent"].strip().rstrip("%"))
            except (KeyError, ValueError, AttributeError):
                continue
            entry = peaks.setdefault(name, {"mem": 0.0, "cpu": 0.0, "cpu_sum": 0.0, "n": 0})
            entry["mem"] = max(entry["mem"], used)
            entry["cpu"] = max(entry["cpu"], cpu)
            entry["cpu_sum"] += cpu
            entry["n"] += 1
    return peaks


def heap_limit_mb(opts: str):
    match = re.search(r"-Xmx(\d+)([kKmMgG]?)", opts or "")
    if not match:
        return None
    number, unit = int(match.group(1)), match.group(2).lower()
    return number * {"k": 1 / 1024, "m": 1, "g": 1024, "": 1 / 1048576}[unit]


def main() -> int:
    out, report = Path(sys.argv[1]), Path(sys.argv[2])
    env = read_env(out)
    summaries = {name: read_summary(out, name) for name, _ in SCENARIOS}
    explain = (out / "explain.txt").read_text() if (out / "explain.txt").exists() else ""
    cleanup = (out / "cleanup.txt").read_text() if (out / "cleanup.txt").exists() else ""
    log_path = out / "backend.log"
    backend_log = log_path.read_text(errors="replace").splitlines() if log_path.exists() else []
    stats = read_stats(out)

    set_match = re.search(r"PERF_SET id=(\S+) offers=(\d+)", explain)
    set_offers = int(set_match.group(2)) if set_match else None
    cleanup_offers = re.search(r"PERF_CLEANUP offers=(\d+)", cleanup)
    cleanup_ms = re.findall(r"Time: ([\d.]+) ms", cleanup)

    lat = {name: latency(summaries[name]) for name, _ in SCENARIOS}
    first_p95 = lat["first-page"][0]["p(95)"]
    keyset_p95 = lat["keyset"][0]["p(95)"]
    miss_ms = lat["cold"][0]["max"]

    heap_mb = heap_limit_mb(env.get("backend_java_opts", ""))
    oom = [line for line in backend_log if "OutOfMemoryError" in line]
    cold_ok = rate_of((summaries["cold"] or {}).get("http_req_failed")) == 0
    if heap_mb is None:
        heap_verdict = "NOT EVALUATED (no -Xmx in this profile)"
    elif heap_mb > HEAP_TARGET_MB:
        heap_verdict = "FAIL (heap limit above the target)"
    elif oom or not cold_ok:
        heap_verdict = "FAIL (OutOfMemoryError in the log or the cold search failed)"
    else:
        heap_verdict = "PASS"

    served = [line for line in backend_log if "Search answered source=" in line]
    from_store = sum(1 for line in served if "source=store" in line)
    from_live = sum(1 for line in served if "source=live" in line)
    hit_rate = f"{100 * from_store / len(served):.1f}%" if served else "not measured"

    lines = []
    add = lines.append
    add(f"# Performance report: profile {env.get('profile', '?')}, {env.get('label', 'run')}, {env.get('date', '?')}")
    add("")
    add("Generated by `perf/run.sh` and `perf/report.py`. Nothing in this file is edited by hand. "
        "A value that the run did not produce is shown as `not measured`.")
    add("")
    add("## Targets")
    add("")
    add(f"Stored set size at the plan queries: {f'{set_offers:,} offers' if set_offers is not None else 'not measured'}. "
        "The Targets are defined for a stored 1M-offer set, so a verdict at a smaller profile only says the run did not exceed the number.")
    add("")
    add("| Target | Limit | Measured | Verdict |")
    add("|---|---|---|---|")
    add(f"| First Page p95 | {FIRST_PAGE_TARGET_MS} ms | {ms(first_p95)} | {verdict(first_p95, FIRST_PAGE_TARGET_MS)} |")
    add(f"| Filtered keyset Page p95 | {KEYSET_TARGET_MS} ms | {ms(keyset_p95)} | {verdict(keyset_p95, KEYSET_TARGET_MS)} |")
    peak_backend = next((v["mem"] for k, v in stats.items() if "backend" in k), None)
    add(f"| Backend heap | at most {HEAP_TARGET_MB} MB, no OutOfMemoryError | "
        f"-Xmx {'not set' if heap_mb is None else f'{heap_mb:g} MB'}, "
        f"{len(oom)} OutOfMemoryError lines, peak container memory "
        f"{'not measured' if peak_backend is None else f'{peak_backend:,.0f} MiB'} | {heap_verdict} |")
    add("")
    add("Recorded values, no verdict:")
    add("")
    add("| Value | Recorded |")
    add("|---|---|")
    add(f"| Miss time (cold search, client side) | {ms(miss_ms)} |")
    if cleanup_ms:
        offers = f"{int(cleanup_offers.group(1)):,} offers" if cleanup_offers else "offers not recorded"
        add(f"| Cleanup time of the largest expired set ({offers}) | {ms(float(cleanup_ms[-1]))} |")
    else:
        add("| Cleanup time of an expired set | not measured |")
    add(f"| Cache hit rate (log lines `source=store` over all answered searches) | {hit_rate} ({from_store} store, {from_live} live) |")
    add("")
    add("## Search patterns")
    add("")
    add("| Pattern | p50 | p90 | p95 | p99 | max | Requests |")
    add("|---|---|---|---|---|---|---|")
    for name, title in SCENARIOS:
        row = lat[name][0]
        add(f"| {title} | {ms(row['med'])} | {ms(row['p(90)'])} | {ms(row['p(95)'])} | {ms(row['p(99)'])} | "
            f"{ms(row['max'])} | {requests(summaries[name])} |")
    add("")
    add(f"Routes: {env.get('route1', '?')} (cold, first Page, keyset) and {env.get('route2', '?')} (stampede, "
        f"{env.get('stampede_clients', '?')} clients), date {env.get('search_date', '?')}. Keyset filter: max price "
        f"{env.get('max_price', '?')}, carrier {env.get('carrier', '?')}, up to {env.get('pages', '?')} pages per iteration, "
        f"{env.get('vus', '?')} virtual users for {env.get('duration', '?')}.")
    add("")
    add("## Phases of a miss")
    add("")
    # One INFO line per miss: "Search miss key=<date>:<origin>-<destination> received_alpha=N received_beta=N
    # received_gamma=N stored=N fetch_staging_ms=N dedup_ready_ms=N first_page_ms=N" (CachedFlightSearch.logMiss).
    misses = []
    for line in backend_log:
        found = re.search(r"Search miss (key=\S+(?: \w+=\d+)+)", line)
        if found:
            misses.append(dict(pair.split("=", 1) for pair in found.group(1).split()))
    if misses:
        add("One row per cache miss, parsed from the Backend log line `Search miss`. Received counts the validated "
            "offers each Provider handed to the store, stored the offers of the ready set after deduplication.")
        add("")
        add("| Key | Received alpha | Received beta | Received gamma | Stored | Fetch and staging | "
            "Deduplication and ready | First Page |")
        add("|---|---|---|---|---|---|---|---|")
        for m in misses[:40]:
            add(f"| {m['key']} | {int(m['received_alpha']):,} | {int(m['received_beta']):,} | "
                f"{int(m['received_gamma']):,} | {int(m['stored']):,} | {ms(int(m['fetch_staging_ms']))} | "
                f"{ms(int(m['dedup_ready_ms']))} | {ms(int(m['first_page_ms']))} |")
        if len(misses) > 40:
            add("")
            add(f"{len(misses) - 40} more misses not shown.")
    else:
        add("The Backend logged no `Search miss` lines in this run, so the miss time above is the only timing "
            "of a miss.")
    add("")
    add("## Resource use")
    add("")
    if stats:
        add("Sampled with `docker stats` every 2 seconds. Memory is the container's, not the JVM heap.")
        add("")
        add("| Container | Peak memory | Peak CPU | Mean CPU |")
        add("|---|---|---|---|")
        for name in sorted(stats):
            s = stats[name]
            add(f"| {name} | {s['mem']:,.0f} MiB | {s['cpu']:.0f}% | {s['cpu_sum'] / max(s['n'], 1):.0f}% |")
    else:
        add("No docker stats samples: not measured.")
    add("")
    add("## Environment")
    add("")
    add("| Item | Value |")
    add("|---|---|")
    mib = lambda v: f"{int(v) / 1073741824:.1f} GiB" if v and v.isdigit() else "unknown"
    for label, value in [
        ("Volume profile", env.get("profile")),
        ("Itineraries per Provider per day", env.get("mock_itineraries_per_day")),
        ("Host CPU", env.get("cpu")),
        ("Host cores", env.get("host_cores")),
        ("Host memory", mib(env.get("host_memory_bytes", ""))),
        ("Operating system", env.get("os")),
        ("Docker server", env.get("docker_version")),
        ("Docker CPUs", env.get("docker_cpus")),
        ("Docker memory", mib(env.get("docker_memory_bytes", ""))),
        ("Backend container memory limit", env.get("backend_mem_limit")),
        ("Backend JVM options", env.get("backend_java_opts") or "(none)"),
        ("Mock container memory limit", env.get("mock_mem_limit")),
        ("Mock JVM options", env.get("mock_java_opts") or "(none)"),
        ("Provider timeout", env.get("search_provider_timeout")),
        ("Single-flight wait", env.get("single_flight_wait")),
        ("Postgres image", env.get("postgres_image")),
        ("k6 image", env.get("k6_image")),
        ("Git commit", f"{env.get('git_commit')} ({env.get('git_dirty')} uncommitted files)"),
        ("Started (UTC)", env.get("started")),
    ]:
        add(f"| {label} | {value} |")
    add("")
    add("## Query plans")
    add("")
    add("`EXPLAIN (ANALYZE, BUFFERS)` of the page queries of `PostgresResultStore.filteredPageSql` on the largest stored set, "
        "with literal values (a custom plan). Source: `perf/sql/explain.sql`.")
    add("")
    if explain.strip():
        add("```")
        lines.extend(explain.rstrip().splitlines())
        add("```")
    else:
        add("Not measured: the explain step produced no output.")
    add("")
    add("## Limits of this measurement")
    add("")
    add("- One laptop, one Backend instance, one Postgres, with the Docker limits listed above.")
    add("- Mock latency and data shape are those of the compose stack; nothing here says how real Providers behave.")
    add("- Plans use literal values; the JDBC driver may switch to a generic plan after five executions.")
    add("- Container memory is not the JVM heap. The heap verdict rests on `-Xmx` and the absence of `OutOfMemoryError` in the log.")
    add("")

    report.parent.mkdir(parents=True, exist_ok=True)
    report.write_text("\n".join(lines) + "\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
