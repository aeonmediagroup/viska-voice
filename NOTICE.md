# Viska Voice: license and third-party notices

Viska Voice is free software, licensed under the GNU General Public License,
version 3 or (at your option) any later version (GPL-3.0-or-later). See `LICENSE`.

Copyright (C) 2026 Aeon Media Group AB and Viska contributors.

## Third-party components

All of the following are licensed under the Apache License 2.0 or the MIT License. Both are
compatible with GPL-3.0-or-later when combined into one work.

| Component | Use | License |
|---|---|---|
| AndroidX (Core, Activity, Lifecycle, SavedState, Compose, Material 3) | App framework and UI | Apache-2.0 |
| AndroidX CameraX (core, camera2, lifecycle, view) | QR scanning for pairing | Apache-2.0 |
| ZXing core | QR code decoding | Apache-2.0 |
| OkHttp | WebSocket and HTTP client | Apache-2.0 |
| Kotlin standard library, kotlinx.coroutines, kotlinx.serialization | Language runtime | Apache-2.0 |
| whisper.cpp and ggml (v1.9.5, source in `android/app/src/main/cpp/whisper.cpp`) | On-device speech recognition | MIT |

### whisper.cpp and ggml

whisper.cpp and the ggml tensor library are embedded as source in
`android/app/src/main/cpp/whisper.cpp` (see `VENDOR.md` there for the exact upstream version) and
compiled into the app. The full license text below is also shipped inside the APK
(`assets/licenses/whisper.cpp.txt`) and shown in the app under About / Licenses.

```
MIT License

Copyright (c) 2023-2026 The ggml authors

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```
