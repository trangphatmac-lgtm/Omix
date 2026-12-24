# Third-party notices

## fisproxy-java-sdk

MIT License

Copyright (c) 2026 FisProxy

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

## OpenSSNGScaffoldAndClutch

MIT License

Copyright (c) 2026 Un4nown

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

## NeoRaven AutoBlock2

Omix AutoBlock adapts NeoRaven's `AutoBlock2Module` from revision
`a9b6fcc5ed9b489785e3750a0444154f30527df4` to Fabric 1.21.11 and adds
priority over Aura's built-in blocking. NeoRaven credits OpenExpo for
the original behavior. Its GNU GPL version 3 license text is identical
to the copy in [tritium-music/LICENSE](tritium-music/LICENSE).

## NeoRaven player modules

Omix adapts NeoRaven's `ChestAuraModule` (as `ChestAura2`), `ChestStealerModule`,
`InvManager2Module` and their item selection helpers from revision
`a9b6fcc5ed9b489785e3750a0444154f30527df4` to Fabric 1.21.11. NeoRaven credits
OpenExpo for the chest modules and Myau for the inventory manager. The GNU
GPL version 3 license text is in [tritium-music/LICENSE](tritium-music/LICENSE).

## Tritium Music

Upstream revision `2e786e5f36e74d35fd1cb0bfda13814d70b12637` from
[trangphatmac-lgtm/tritium-music](https://github.com/trangphatmac-lgtm/tritium-music).
The vendored source includes the original GPLv3 license and the third-party
component and media terms, including the Folia portions under AGPLv3.

The mod builds the player from `tritium-music/` and includes its notices under
`META-INF/tritium/` inside the mod JAR. The integration adapts its GLFW surface,
input, lifecycle and Minecraft music renderers for Fabric 1.21.11.

## DeepSeek Harness

Omix bundles @deepseek-ai/dsh 0.2.3-alpha.3 (MIT), its production dependency graph and pnpm 11.7.0 (MIT). Upstream: https://github.com/deepseek-ai/deepseek-harness . Per-package license and notice files remain in the runtime archives. Native system primitives use BSD-3-Clause; dependency versions and integrity are recorded in src-web/src-ai-harness/package-lock.json. No Electron application or Node executable is embedded.