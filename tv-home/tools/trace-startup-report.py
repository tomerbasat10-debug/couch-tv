"""Summarises a couch-tv startup trace (tools/trace.sh startup): what the main thread did before the first frame.

    python -I tv-home/tools/trace-startup-report.py path/to/couchtv-startup-*.pftrace

Prints the app's process start -> first frame drawn, the longest slices on its main thread in that window (with
their nesting depth), and how long the main thread spent running, runnable (waiting for a CPU) and blocked.
"""
import sys
from perfetto.trace_processor import TraceProcessor

PKG = "app.couchtv.launcher"


def main(path: str) -> None:
    tp = TraceProcessor(trace=path)
    proc = tp.query(f"select upid, pid, start_ts from process where name = '{PKG}' order by start_ts limit 1").as_pandas_dataframe()
    if proc.empty:
        print("no couch-tv process in this trace"); return
    upid, pid = int(proc.upid[0]), int(proc.pid[0])
    main_utid = int(tp.query(f"select utid from thread where upid = {upid} and tid = {pid}").as_pandas_dataframe().utid[0])
    t0 = tp.query(f"select min(ts) as t from slice join thread_track on slice.track_id = thread_track.id where utid = {main_utid}").as_pandas_dataframe().t[0]
    first = tp.query(
        f"select min(s.ts + s.dur) as t from slice s join thread_track tt on s.track_id = tt.id join thread t using(utid) "
        f"where t.upid = {upid} and (s.name like 'Choreographer#doFrame%' or s.name = 'DrawFrame' or s.name like 'DrawFrames%')"
    ).as_pandas_dataframe().t[0]
    end = first if first == first and first else t0 + 3_000_000_000
    print(f"pid {pid}: first main-thread slice -> first frame done: {(end - t0) / 1e6:.0f} ms")
    print("\nlongest main-thread slices before the first frame (ms, depth, name):")
    top = tp.query(
        f"select s.name, s.dur, s.depth from slice s join thread_track tt on s.track_id = tt.id "
        f"where tt.utid = {main_utid} and s.ts < {end} order by s.dur desc limit 25"
    ).as_pandas_dataframe()
    for _, r in top.iterrows():
        print(f"  {r.dur / 1e6:8.1f}  {int(r.depth):2d}  {r['name'][:110]}")
    print("\nmain thread states before the first frame (ms):")
    st = tp.query(
        f"select state, sum(dur) as d from thread_state where utid = {main_utid} and ts >= {t0} and ts < {end} group by state order by d desc"
    ).as_pandas_dataframe()
    for _, r in st.iterrows():
        print(f"  {r.state:4s} {r.d / 1e6:8.1f}")
    other = tp.query(
        f"select t.name, sum(s.dur) as d from slice s join thread_track tt on s.track_id = tt.id join thread t using(utid) "
        f"where t.upid = {upid} and t.tid != {pid} and s.depth = 0 and s.ts < {end} group by t.name order by d desc limit 8"
    ).as_pandas_dataframe()
    print("\nbusiest other threads of the app before the first frame (ms of top-level slices):")
    for _, r in other.iterrows():
        print(f"  {r.d / 1e6:8.1f}  {r['name']}")


if __name__ == "__main__":
    main(sys.argv[1])
