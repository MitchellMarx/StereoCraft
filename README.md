# StereoCraft: Stereoscopic 3D (Angelica edition)

Side-by-side (SBS) stereoscopic 3D rendering for Minecraft **1.7.10** on the [Angelica](https://github.com/GTNewHorizons/Angelica) renderer (GTNH's Iris/Sodium/Embeddium fork). Splits the Minecraft window into left and right eye views with a configurable interpupillary distance (IPD), producing a stereoscopic image for 3D TVs, 3D monitors, SBS-capable HMDs, and VR passthrough virtual monitors.

This is the 1.7.10 sibling of the [Fabric 1.21.11 StereoCraft mod](https://github.com/MitchellMarx/Stereoscopic) — same features, ported to Angelica's renderer and Forge 1.7.10.

# About this fork

StereoCraft was created by Mitchell Samora, who wrote the stereo renderer, the per-eye framebuffer design, the async cursor and the self-tests. This fork keeps it working on the current GTNH release. My changes:

- **Angelica 2.2.46 port (GTNH 2.9.2):** Angelica split its GL state manager and changed how shader matrix uniforms rotate between frames, which crashed world load with a shaderpack. I retargeted the affected mixins and mirrored the new per-frame matrix logic with per-eye slots.
- **Black right eye under shaders:** Angelica 2.2 added a shader "parity flip" that alternates framebuffer sets. Those odd framebuffers were never remapped per eye, so the right eye rendered into the left eye's bank. I turn parity flip off at pipeline construction so Iris uses the copy path the mod already remaps.
- **Right eye depth textures** (`angelica-sdlgpu` branch): the right eye was sampling the left eye's depth textures.
- **Linux cursor noise:** the Windows-only cursor code no longer throws a stack trace on Linux; it logs one line and stays off.

I am developing this fork with `SBS_FULL` on a VITURE Luma Ultra with GTNH 2.9.2 on Fedora Linux (Nobara).

## Requirements

- Minecraft **1.7.10**
- Forge **10.13.4.1614** or later
- Java **17** (via Angelica's `lwjgl3ify` + `jvmDowngrader` chain — same JVM GTNH uses)
- [Angelica](https://github.com/GTNewHorizons/Angelica) **2.2.46** (the version in GTNH 2.9.2; hard dependency, bundles Sodium, Embeddium and Iris). Other 2.2.x builds may work but aren't tested.
- [GTNHLib](https://github.com/GTNewHorizons/GTNHLib) **0.9.68** or later

## Optional

- A shaderpack loaded through Angelica's bundled Iris — tested against BSL and Complementary Reimagined / Unbound. DH (Distant Horizons) terrain alignment is supported under shaders.
- Reverse-SBS displays / VR passthrough virtual monitors — toggle **Swap eyes** in Sodium options.

## Installation

1. Install Forge 10.13.4.1614+ for Minecraft 1.7.10 (use a launcher that supports Java 17 — e.g. PrismLauncher with the GTNH meta).
2. Install [Angelica](https://github.com/GTNewHorizons/Angelica) `2.2.46` and [GTNHLib](https://github.com/GTNewHorizons/GTNHLib) `0.9.68+` into your `mods/` folder. A GTNH 2.9.2 instance already has both.
3. Grab `stereoscopic-vX.Y.Z.jar` from the [GitHub releases](../../releases) page and drop it into `mods/`.
4. Launch the game.

## Configuration

Open the in-game options menu and go to **Video Settings → Sodium → Stereoscopic** (added by our Sodium options-page integration). From there:

- **Mode** — `OFF`, `SBS_HALF`, or `SBS_FULL` (cycles). `SBS_HALF` renders each eye at the full window aspect squeezed 2:1 into its half — for 3D TVs/receivers that stretch each half back to full width. `SBS_FULL` renders each eye at the per-eye `(W/2)/H` aspect presented as-is — for double-wide desktops (e.g. 3840×1080) and full-SBS inputs. Turning stereo on/off triggers an Iris pipeline rebuild on the next frame (brief flash); switching between HALF and FULL does not.
- **IPD (mm)** — interpupillary distance, 55–100 mm (above ~77 mm is exaggerated hyperstereo). Default 64 mm.
- **Convergence (blocks)** — off-axis convergence distance. Objects at this depth sit at the screen plane (zero parallax); closer pops out, farther recedes. 0 = parallel-axis (no shear, everything pops out). Default 4.
- **Swap eyes** — flip which eye-render goes to which physical eye. Toggle if depth looks inverted on your display.

Persistent settings live at `config/stereoscopic.cfg` (standard Forge config format). Manual edits round-trip cleanly through the in-game options page.

## Compatibility

- **Iris shaderpacks**: BSL, Complementary Reimagined, Complementary Unbound (all tested). Per-eye colortex banking keeps each eye's temporal slots (PBR reflection cache, TAA history, screen-space colored blocklight) separate so eyes don't cross-contaminate. DH-projection shear restoration keeps Distant Horizons terrain aligned with regular chunks under shaders.
- **Distant Horizons**: works under shaders (Iris's DH path is shear-corrected per eye) and without shaders. Tested with 3.4.1.
- **Xaero's minimap**: minimap renders once per frame (gated by frame counter), not twice — won't double-draw under our two-pass renderWorld.
- **ChromaticTooltips**: tooltip overlay positions per eye.
- **HUDCaching** (Angelica feature): HUD caches at full resolution once per frame, then blit-duplicates per eye.

## Known limitations

- **Async cursor presents Windows-only**: the cursor-mirroring feature that keeps the OS cursor smooth at low FPS uses Win32 cursor APIs. On Linux/macOS it switches itself off (one log line at startup), and the cursor will only appear in one eye while a screen (inventory, chat, options) is open.
- **NEI overlay**: works, but extra-large item tooltips may slightly clip at the eye-half boundary because NEI's overlay uses display-pixel coords.
- **Iris pipeline first-frame rebuild**: on world load, Iris loads its pipeline once before our stereo state is published. We auto-trigger a rebuild on the first stereo-active frame — you may see a one-frame flash.
- **Sodium chunk visibility cull**: BFS skipped on the second eye (chunks visible to one eye are visible to the other at typical IPD). At extreme IPD / convergence settings near a chunk boundary you might see a missing-chunk artifact for one frame.

## Screenshot and demo

<!-- TODO ![StereoCraft in SBS mode](docs/screenshot.png)  -->
<img width="960" height="263" alt="2026-12-12_10 18 45" src="https://github.com/user-attachments/assets/ea47aec8-d143-4e37-aeb7-80fa41868a90" />
<!-- TODO: add a short clip, e.g. docs/demo.gif or a video link: GTNH 2.9.2 base with a shaderpack, SBS_FULL -->

## What's next

An anchored big-screen mode for 6DoF glasses: the game sits on a virtual screen fixed in the room while the HUD stays locked to your view.

## License

LGPL-3.0-only. See [LICENSE](LICENSE).
