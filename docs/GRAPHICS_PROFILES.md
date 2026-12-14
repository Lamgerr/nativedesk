# Graphics profiles

NativeDesk chooses a starting renderer from `Build.SOC_MODEL`, `Build.HARDWARE`,
`Build.BOARD`, the manufacturer/model strings, and `ro.hardware.vulkan`. These
values are not standardized, so the table is a safe default, not a hard rule.
The desktop supervisor verifies the renderer and repairs to software when a
driver fails.

## Recommended defaults

| Device family | Examples | GPU | Renderer | Packages | Fallback |
|---|---|---|---|---|---|
| Snapdragon 8 Gen 1–3, 8s | Snapdragon Galaxy S22–S24, OnePlus 11/12, Xiaomi 13/14 | Adreno 7xx | `zink` (Turnip) | `mesa-zink`, `mesa-vulkan-icd-freedreno`, `vulkan-loader-generic`, `virglrenderer` | `virgl_angle`, then software |
| Snapdragon 870/888/778 | Galaxy S21 FE, Mi 11, POCO F4 | Adreno 6xx | `zink` (Turnip) | same as above | `virgl_angle`, then software |
| Snapdragon 7/6/4 Gen | Galaxy A5x, Redmi Note, Moto G | Adreno 6xx/7xx | `zink` | same as above | `virgl_angle`, then software |
| Google Tensor G1–G4 | Pixel 6/7/8/9, Pixel Tablet | Mali-G78/G710/G715 | `virgl_angle` | `mesa`, `virglrenderer`, `angle-android`, `virglrenderer-android` | software |
| Exynos with AMD RDNA | Galaxy S22/S23/S24 Exynos | Xclipse 920/940 | `virgl_angle` | same as Mali | `zink`, then software |
| Exynos Mali | Galaxy A54/A55, Tab S9 FE | Mali-G68/G78 | `virgl_angle` | same as Mali | software |
| MediaTek Dimensity | Xiaomi 13T, OnePlus Nord, Redmi K series | Mali-G57/G68/G710/G715 | `virgl_angle` | same as Mali | software |
| MediaTek Helio/PowerVR | Redmi 9/10, Nokia G series | PowerVR | `virgl_angle` | same as Mali | software |
| Chromebooks / x86 containers | Acer/HP/Lenovo Chromebooks, Crostini | Intel/AMD iGPU | `virgl` | `mesa`, `virglrenderer`, `vulkan-loader-generic` | software |
| Low RAM (<3 GB) | entry-level phones/tablets | any | `software` | `mesa`, `vulkan-loader-generic` | software |

## Tuning notes

- Prefer 4 GB+ free RAM and 5 GB free storage before installing a full desktop.
- On Adreno, Turnip (`mesa-vulkan-icd-freedreno`) plus Zink is usually faster
  than VirGL, but vendor Vulkan drivers vary. If Zink fails, use
  `virgl_angle` and keep software as the last resort.
- On Mali/Xclipse/PowerVR, VirGL + ANGLE avoids most vendor GL bugs.
- Chromebooks often expose no GPU inside the Android container; VirGL may
  silently fall back to llvmpipe. Check `glxinfo -B` and prefer software if the
  renderer string contains `llvmpipe`.
- Tablets with high-resolution panels benefit more from `virgl_angle` than
  from Zink because ANGLE handles scaling and GLES paths well.
- The app writes the selected renderer to `~/.nativedesk/render.env`; the
  supervisor can switch it to software after repeated renderer failures.

## Collection method

1. Read `getprop ro.soc.model`, `getprop ro.soc.manufacturer`,
   `getprop ro.hardware`, `getprop ro.board.platform`, and
   `getprop ro.hardware.vulkan`.
2. Read `Build.SOC_MODEL`, `Build.SOC_MANUFACTURER`, `Build.HARDWARE`,
   `Build.BOARD`, `Build.MANUFACTURER`, and `Build.MODEL`.
3. Match the normalized string against `GraphicsProfiles`.
4. Run `glxinfo -B` after the first desktop start; if it reports `llvmpipe` or
   fails, use the repair ladder's software-rendering rung.
