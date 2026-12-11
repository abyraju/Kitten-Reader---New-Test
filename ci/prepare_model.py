#!/usr/bin/env python3
"""
Prepares the Kokoro voice package for the app (runs in CI).

  1. Downloads sherpa-onnx's Kokoro package (English + Chinese, 53 voices, espeak-ng data, lexicon).
  2. Makes the model smaller (int8) so it fits comfortably on a 4 GB phone: tries the official int8 package,
     then two ways of quantizing the full model ourselves.
  3. Checks each candidate against the full-size model by actually speaking test sentences:
     valid audio, same length, similar sound. The first one that passes is used; the full model is the last resort.
  4. Checks that a blended custom voice written into a spare voice slot really works in the engine.
  5. Writes app/src/main/assets/kokoro.zip and prints a report (size, speed, memory).

Usage: prepare_model.py <work_dir> <assets_dir>
       prepare_model.py --bench <model> <voices> <pkg_dir> <out_prefix>     (internal)
"""
import json
import os
import shutil
import subprocess
import sys
import tarfile
import time
import zipfile

import numpy as np

VERSION = "v1_0"
BASE_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models"
STYLES, DIM = 510, 256
SENTENCES = [
    "The old lantern flickered, and somebody whispered my name in the dark.",
    "Carl and Donut walked down the stairs to the third floor, where Mordecai was waiting.",
    "It cost twenty five dollars, and nobody said a word.",
    "\"I don't think that's a good idea,\" she said, and he laughed.",
    "Welcome to the dungeon, crawler. You have three minutes to prepare.",
    "He had walked for what felt like hours through the flooded corridors, and when at last he saw the light "
    "ahead he began to run, ignoring the pain in his legs and the water splashing around his knees.",
]
SIDS = [3, 11]            # af_heart, am_adam


# ─── Engine helpers ──────────────────────────────────────────────────────────

def make_tts(model, voices, pkg, threads=4):
    import sherpa_onnx
    lex = ",".join(p for p in (os.path.join(pkg, "lexicon-us-en.txt"), os.path.join(pkg, "lexicon-zh.txt")) if os.path.exists(p))
    kokoro = sherpa_onnx.OfflineTtsKokoroModelConfig(
        model=model, voices=voices, tokens=os.path.join(pkg, "tokens.txt"),
        lexicon=lex, data_dir=os.path.join(pkg, "espeak-ng-data"))
    cfg = sherpa_onnx.OfflineTtsConfig(
        model=sherpa_onnx.OfflineTtsModelConfig(kokoro=kokoro, num_threads=threads, debug=False, provider="cpu"))
    cfg.silence_scale = 1.0                 # same as the app: no squeezing of natural pauses
    assert cfg.validate(), "sherpa-onnx rejected the configuration"
    return sherpa_onnx.OfflineTts(cfg)


def speak(tts, text, sid):
    g = tts.generate(text, sid=sid, speed=1.0)
    return np.asarray(g.samples, dtype=np.float32), g.sample_rate


def ltas(x, sr, n_fft=1024):
    """Long-term average spectrum in dB (100 Hz to 8 kHz)."""
    if len(x) < n_fft:
        x = np.pad(x, (0, n_fft - len(x)))
    win = np.hanning(n_fft)
    frames = np.lib.stride_tricks.sliding_window_view(x, n_fft)[::n_fft // 2]
    spec = np.abs(np.fft.rfft(frames * win, axis=1)) ** 2
    mean = spec.mean(axis=0) + 1e-12
    freqs = np.fft.rfftfreq(n_fft, 1.0 / sr)
    sel = (freqs >= 100) & (freqs <= 8000)
    return 10 * np.log10(mean[sel])


def ltas_distance(a, b, sr):
    return float(np.sqrt(np.mean((ltas(a, sr) - ltas(b, sr)) ** 2)))


def frames_of(x, n_fft=2048, hop=512):
    if len(x) < n_fft:
        x = np.pad(x, (0, n_fft - len(x)))
    return np.lib.stride_tricks.sliding_window_view(x, n_fft)[::hop] * np.hanning(n_fft)


def tonality_p95(x, sr):
    """How 'whistly' the voiced frames are: strongest spectral peak vs. the median, 1-6 kHz, 95th percentile (dB)."""
    f = frames_of(x)
    mag = np.abs(np.fft.rfft(f, axis=1)) + 1e-9
    freqs = np.fft.rfftfreq(2048, 1.0 / sr)
    band = mag[:, (freqs >= 1000) & (freqs <= 6000)]
    energy = np.sqrt((f ** 2).mean(axis=1))
    voiced = energy > 0.25 * np.median(energy[energy > 0]) if (energy > 0).any() else energy > 0
    if not voiced.any():
        return 0.0
    ratio = 20 * np.log10(band.max(axis=1) / np.median(band, axis=1))
    return float(np.percentile(ratio[voiced], 95))


def hf_share_db(x, sr):
    """Energy above 4 kHz relative to the total, in dB (higher = brighter / harsher)."""
    f = frames_of(x)
    p = (np.abs(np.fft.rfft(f, axis=1)) ** 2).sum(axis=0) + 1e-12
    freqs = np.fft.rfftfreq(2048, 1.0 / sr)
    return float(10 * np.log10(p[freqs >= 4000].sum() / p.sum()))


def onset_burst_db(x, sr):
    """Level of the first 120 ms relative to the next 400 ms (a steady 'eee' at the start shows up as a high value)."""
    a, b = x[: int(0.12 * sr)], x[int(0.12 * sr): int(0.52 * sr)]
    if len(a) == 0 or len(b) == 0:
        return 0.0
    return float(20 * np.log10((np.sqrt(np.mean(a ** 2)) + 1e-9) / (np.sqrt(np.mean(b ** 2)) + 1e-9)))


def describe(prefix, res):
    """Average sound-quality indicators over all test clips of one candidate."""
    t, h, o = [], [], []
    for it in res["items"]:
        x = np.load(f"{prefix}_{it['sid']}_{it['i']}.npy")
        t.append(tonality_p95(x, it["sr"])); h.append(hf_share_db(x, it["sr"])); o.append(onset_burst_db(x, it["sr"]))
    return {"tonality": float(np.mean(t)), "hf_share": float(np.mean(h)), "onset": float(np.mean(o))}


def bench(model, voices, pkg, out_prefix):
    """Runs in its own process so peak memory is this model's alone."""
    t0 = time.time()
    tts = make_tts(model, voices, pkg)
    load_s = time.time() - t0
    res = {"load_s": load_s, "items": []}
    audio_total, time_total = 0.0, 0.0
    for sid in SIDS:
        for i, s in enumerate(SENTENCES):
            t = time.time()
            x, sr = speak(tts, s, sid)
            dt = time.time() - t
            np.save(f"{out_prefix}_{sid}_{i}.npy", x)
            audio_total += len(x) / sr
            time_total += dt
            res["items"].append({"sid": sid, "i": i, "sr": sr, "seconds": len(x) / sr, "rms": float(np.sqrt(np.mean(x ** 2))) if len(x) else 0.0,
                                 "finite": bool(np.isfinite(x).all()), "gen_s": dt})
    res["rtf"] = time_total / max(audio_total, 1e-9)
    # VmHWM is this process's own peak; ru_maxrss would also carry over the parent's peak across exec.
    hwm_kb = 0
    for line in open("/proc/self/status"):
        if line.startswith("VmHWM:"):
            hwm_kb = int(line.split()[1])
    res["peak_rss_mb"] = hwm_kb / 1024.0
    json.dump(res, open(out_prefix + ".json", "w"))


def run_bench(name, model, voices, pkg, work):
    prefix = os.path.join(work, "bench_" + name)
    r = subprocess.run([sys.executable, __file__, "--bench", model, voices, pkg, prefix], capture_output=True, text=True)
    if r.returncode != 0:
        print(f"[{name}] benchmark crashed:\n{r.stdout[-2000:]}\n{r.stderr[-3000:]}")
        return None
    return json.load(open(prefix + ".json")), prefix


def judge(name, res, prefix, base_res, base_prefix):
    """True if the candidate sounds like the full-size model."""
    ok = True
    notes = []
    dists = []
    for it, bit in zip(res["items"], base_res["items"]):
        tag = f"sid{it['sid']}#{it['i']}"
        if not it["finite"] or it["rms"] < 0.01 or it["rms"] > 0.6:
            ok = False; notes.append(f"{tag}: bad level rms={it['rms']:.4f}")
        ratio = it["seconds"] / max(bit["seconds"], 1e-6)
        if not 0.9 <= ratio <= 1.1:
            ok = False; notes.append(f"{tag}: length ratio {ratio:.2f}")
        a = np.load(f"{prefix}_{it['sid']}_{it['i']}.npy")
        b = np.load(f"{base_prefix}_{it['sid']}_{it['i']}.npy")
        d = ltas_distance(a, b, it["sr"])
        dists.append(d)
        if d > 5.0:
            ok = False; notes.append(f"{tag}: spectrum differs by {d:.1f} dB")
    res["ltas_dist"] = float(np.mean(dists)) if dists else 0.0
    print(f"[{name}] {'PASS' if ok else 'FAIL'}  spectrum-diff(mean)={res['ltas_dist']:.2f}dB  rtf={res['rtf']:.2f} load={res['load_s']:.1f}s peak_rss={res['peak_rss_mb']:.0f}MB  " + "; ".join(notes[:6]))
    return ok


# ─── Packaging steps ─────────────────────────────────────────────────────────

def download(url, dest):
    r = subprocess.run(["curl", "-fL", "--retry", "3", "--retry-delay", "5", "-o", dest, url])
    return r.returncode == 0 and os.path.getsize(dest) > 1_000_000


def extract(tarball, out):
    os.makedirs(out, exist_ok=True)
    with tarfile.open(tarball) as t:
        t.extractall(out, filter="data")
    for d in os.listdir(out):
        p = os.path.join(out, d)
        if os.path.isdir(p) and (os.path.exists(os.path.join(p, "model.onnx")) or os.path.exists(os.path.join(p, "model.int8.onnx"))):
            return p
    raise SystemExit(f"No model found inside {tarball}")


def quantize(src, dst, ops):
    import onnx
    from onnxruntime.quantization import QuantType, quantize_dynamic
    quantize_dynamic(src, dst, weight_type=QuantType.QUInt8, op_types_to_quantize=ops)
    q = onnx.load(dst)
    orig = onnx.load(src, load_external_data=False)
    del q.metadata_props[:]
    q.metadata_props.extend(orig.metadata_props)       # sherpa-onnx reads n_speakers, sample_rate, ... from here
    onnx.save(q, dst)


def blend_check(model, pkg, work, base_prefix):
    """Writes a blend into the last voice slot and checks the engine speaks with it."""
    voices = np.fromfile(os.path.join(pkg, "voices.bin"), dtype="<f4")
    row = STYLES * DIM
    n = voices.size // row
    assert voices.size == n * row, f"voices.bin size {voices.size} is not a multiple of {row}"
    assert n >= 54 or n == 53, f"unexpected voice count {n}"
    mixed = voices.copy()
    mixed[(n - 1) * row:n * row] = 0.5 * voices[3 * row:4 * row] + 0.5 * voices[21 * row:22 * row]     # af_heart + bf_emma
    path = os.path.join(work, "voices_blend.bin")
    mixed.astype("<f4").tofile(path)
    tts = make_tts(model, path, pkg)
    assert tts.num_speakers == n, f"engine reports {tts.num_speakers} speakers, file has {n}"
    x, sr = speak(tts, SENTENCES[0], n - 1)
    heart = np.load(f"{base_prefix}_3_0.npy")
    d = ltas_distance(x, heart, sr)
    ratio = (len(x) / sr) / (len(heart) / sr)
    rms = float(np.sqrt(np.mean(x ** 2)))
    print(f"[blend] slot {n - 1}: rms={rms:.3f} length ratio vs af_heart={ratio:.2f} spectral distance={d:.2f} dB")
    assert np.isfinite(x).all() and 0.01 < rms < 0.6, "blended voice produced invalid audio"
    assert 0.7 < ratio < 1.4, "blended voice has an implausible length"
    assert d > 0.05, "blended voice is identical to af_heart: the slot edit had no effect"
    return n


def main():
    work, assets = os.path.abspath(sys.argv[1]), os.path.abspath(sys.argv[2])
    os.makedirs(work, exist_ok=True)
    os.makedirs(assets, exist_ok=True)

    # 1. Full-size package (always needed: it is the reference and the last resort).
    tar = os.path.join(work, f"kokoro-multi-lang-{VERSION}.tar.bz2")
    if not download(f"{BASE_URL}/kokoro-multi-lang-{VERSION}.tar.bz2", tar):
        raise SystemExit("Could not download the Kokoro package from sherpa-onnx releases")
    pkg = extract(tar, os.path.join(work, "full"))
    os.remove(tar)
    full_model = os.path.join(pkg, "model.onnx")
    voices = os.path.join(pkg, "voices.bin")
    print(f"Package: {pkg}  model.onnx={os.path.getsize(full_model) / 1e6:.0f} MB  voices.bin={os.path.getsize(voices) / 1e6:.1f} MB")

    base = run_bench("fp32", full_model, voices, pkg, work)
    if base is None:
        raise SystemExit("The full-size model failed to speak. Aborting.")
    base_res, base_prefix = base
    if not all(i["finite"] and i["rms"] > 0.01 for i in base_res["items"]):
        raise SystemExit("The full-size model produced invalid audio. Aborting.")
    print(f"[fp32] reference: rtf={base_res['rtf']:.2f} load={base_res['load_s']:.1f}s peak_rss={base_res['peak_rss_mb']:.0f}MB")

    # 2/3. Candidates, smallest first.
    candidates = []                                    # (name, model path)
    int8_tar = os.path.join(work, "int8.tar.bz2")
    if download(f"{BASE_URL}/kokoro-int8-multi-lang-{VERSION}.tar.bz2", int8_tar):
        try:
            d = extract(int8_tar, os.path.join(work, "int8pkg"))
            m = os.path.join(d, "model.int8.onnx")
            candidates.append(("official-int8", m if os.path.exists(m) else os.path.join(d, "model.onnx")))
        except SystemExit as e:
            print("official int8 package unusable:", e)
    else:
        print("No official int8 package for this version; quantizing ourselves.")
    for name, ops in (("int8-all", None), ("int8-matmul", ["MatMul", "Gemm", "LSTM"])):
        out = os.path.join(work, f"model.{name}.onnx")
        try:
            t = time.time()
            quantize(full_model, out, ops)
            print(f"[{name}] quantized in {time.time() - t:.0f}s -> {os.path.getsize(out) / 1e6:.0f} MB")
            candidates.append((name, out))
        except Exception as e:                          # noqa: BLE001
            print(f"[{name}] quantization failed: {e}")

    # Measure every candidate (no early exit) so the choice is made on numbers, not on order.
    rows = [("fp32", full_model, base_res, True)]
    for name, model in candidates:
        got = run_bench(name, model, voices, pkg, work)
        if got is None:
            continue
        res, prefix = got
        rows.append((name, model, res, judge(name, res, prefix, base_res, base_prefix)))

    base_d = describe(base_prefix, base_res)
    print("\ncandidate         size    rtf   load   peak-mem  spectrum-diff  whistle(dB)  bright(dB)  onset(dB)  ok")
    print(f"{'fp32':<16} {os.path.getsize(full_model) / 1e6:5.0f}MB {base_res['rtf']:5.2f} {base_res['load_s']:5.1f}s {base_res['peak_rss_mb']:7.0f}MB        (ref)    {base_d['tonality']:8.1f}   {base_d['hf_share']:8.1f}   {base_d['onset']:8.1f}  yes")
    for name, model, res, ok in rows[1:]:
        d = describe(os.path.join(work, "bench_" + name), res)
        print(f"{name:<16} {os.path.getsize(model) / 1e6:5.0f}MB {res['rtf']:5.2f} {res['load_s']:5.1f}s {res['peak_rss_mb']:7.0f}MB  {res['ltas_dist']:10.2f}dB  {d['tonality']:8.1f}   {d['hf_share']:8.1f}   {d['onset']:8.1f}  {'yes' if ok else 'NO'}")

    # The full-size model is the reference for sound quality, so it is the default. A smaller model is used only if
    # it saves a lot of memory (25% or more), is almost indistinguishable (spectrum within 1.5 dB) and is not slower.
    fp = base_res
    eligible = [r for r in rows[1:] if r[3] and r[2]["peak_rss_mb"] <= fp["peak_rss_mb"] * 0.75
                and r[2]["ltas_dist"] <= 1.5 and r[2]["rtf"] <= fp["rtf"] * 1.1]
    if eligible:
        chosen_name, chosen_model, chosen_res, _ = min(eligible, key=lambda r: r[2]["peak_rss_mb"])
    else:
        chosen_name, chosen_model, chosen_res = "fp32", full_model, base_res
    print(f"Chosen: {chosen_name}")

    # 4. The blend mechanism, on the model that will ship.
    n = blend_check(chosen_model, pkg, work, base_prefix)

    # 5. Package.
    zpath = os.path.join(assets, "kokoro.zip")
    with zipfile.ZipFile(zpath, "w", zipfile.ZIP_STORED) as z:
        z.write(chosen_model, "model.onnx")
        z.write(voices, "voices_base.bin")
        for f in ("tokens.txt", "lexicon-us-en.txt", "lexicon-zh.txt"):
            if os.path.exists(os.path.join(pkg, f)):
                z.write(os.path.join(pkg, f), f)
        data = os.path.join(pkg, "espeak-ng-data")
        for root, _, files in os.walk(data):
            for f in files:
                full = os.path.join(root, f)
                z.write(full, os.path.join("espeak-ng-data", os.path.relpath(full, data)))
    report = (
        f"Model shipped: {chosen_name}\n"
        f"model.onnx: {os.path.getsize(chosen_model) / 1e6:.0f} MB   kokoro.zip: {os.path.getsize(zpath) / 1e6:.0f} MB\n"
        f"voices in file: {n}  (custom voices use slots {n - 1} down to 28)\n"
        f"CI x86 speed: real-time factor {chosen_res['rtf']:.2f}  (below 1 = faster than speech), load {chosen_res['load_s']:.1f}s, peak memory {chosen_res['peak_rss_mb']:.0f} MB\n"
    )
    open(os.path.join(work, "model-report.txt"), "w").write(report)
    print("\n" + report)


if __name__ == "__main__":
    if len(sys.argv) > 1 and sys.argv[1] == "--bench":
        bench(*sys.argv[2:6])
    else:
        main()
