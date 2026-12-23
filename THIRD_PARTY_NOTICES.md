# Third-party notices

## Geist and Geist Mono (fonts)

Embedded in PhantomPad.App (`host/src/PhantomPad.App/Fonts`) and the Android app (`android/app/src/main/res/font`). Source: https://github.com/vercel/geist-font

```text
Copyright 2026 The Geist Project Authors (https://github.com/vercel/geist-font)

This Font Software is licensed under the SIL Open Font License, Version 1.1.
This license is copied below, and is also available with a FAQ at:
https://openfontlicense.org


-----------------------------------------------------------
SIL OPEN FONT LICENSE Version 1.1 - 26 February 2007
-----------------------------------------------------------

PREAMBLE
The goals of the Open Font License (OFL) are to stimulate worldwide
development of collaborative font projects, to support the font creation
efforts of academic and linguistic communities, and to provide a free and
open framework in which fonts may be shared and improved in partnership
with others.

The OFL allows the licensed fonts to be used, studied, modified and
redistributed freely as long as they are not sold by themselves. The
fonts, including any derivative works, can be bundled, embedded, 
redistributed and/or sold with any software provided that any reserved
names are not used by derivative works. The fonts and derivatives,
however, cannot be released under any other type of license. The
requirement for fonts to remain under this license does not apply
to any document created using the fonts or their derivatives.

DEFINITIONS
"Font Software" refers to the set of files released by the Copyright
Holder(s) under this license and clearly marked as such. This may
include source files, build scripts and documentation.

"Reserved Font Name" refers to any names specified as such after the
copyright statement(s).

"Original Version" refers to the collection of Font Software components as
distributed by the Copyright Holder(s).

"Modified Version" refers to any derivative made by adding to, deleting,
or substituting -- in part or in whole -- any of the components of the
Original Version, by changing formats or by porting the Font Software to a
new environment.

"Author" refers to any designer, engineer, programmer, technical
writer or other person who contributed to the Font Software.

PERMISSION & CONDITIONS
Permission is hereby granted, free of charge, to any person obtaining
a copy of the Font Software, to use, study, copy, merge, embed, modify,
redistribute, and sell modified and unmodified copies of the Font
Software, subject to the following conditions:

1) Neither the Font Software nor any of its individual components,
in Original or Modified Versions, may be sold by itself.

2) Original or Modified Versions of the Font Software may be bundled,
redistributed and/or sold with any software, provided that each copy
contains the above copyright notice and this license. These can be
included either as stand-alone text files, human-readable headers or
in the appropriate machine-readable metadata fields within text or
binary files as long as those fields can be easily viewed by the user.

3) No Modified Version of the Font Software may use the Reserved Font
Name(s) unless explicit written permission is granted by the corresponding
Copyright Holder. This restriction only applies to the primary font name as
presented to the users.

4) The name(s) of the Copyright Holder(s) or the Author(s) of the Font
Software shall not be used to promote, endorse or advertise any
Modified Version, except to acknowledge the contribution(s) of the
Copyright Holder(s) and the Author(s) or with their explicit written
permission.

5) The Font Software, modified or unmodified, in part or in whole,
must be distributed entirely under this license, and must not be
distributed under any other license. The requirement for fonts to
remain under this license does not apply to any document created
using the Font Software.

TERMINATION
This license becomes null and void if any of the above conditions are
not met.

DISCLAIMER
THE FONT SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND,
EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO ANY WARRANTIES OF
MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT
OF COPYRIGHT, PATENT, TRADEMARK, OR OTHER RIGHT. IN NO EVENT SHALL THE
COPYRIGHT HOLDER BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
INCLUDING ANY GENERAL, SPECIAL, INDIRECT, INCIDENTAL, OR CONSEQUENTIAL
DAMAGES, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING
FROM, OUT OF THE USE OR INABILITY TO USE THE FONT SOFTWARE OR FROM
OTHER DEALINGS IN THE FONT SOFTWARE.

```

## ViGEmBus (virtual controller driver)

Bundled as an optional driver installer (`ViGEmBus_1.22.0_x64_x86_arm64.exe`, downloaded at build time and verified by SHA-256) and installed conditionally when missing or older than 1.22.0. Source: https://github.com/nefarius/ViGEmBus

```text
BSD 3-Clause License

Copyright (c) 2016-2020, Nefarius Software Solutions e.U.
All rights reserved.

Redistribution and use in source and binary forms, with or without
modification, are permitted provided that the following conditions are met:

1. Redistributions of source code must retain the above copyright notice, this
   list of conditions and the following disclaimer.

2. Redistributions in binary form must reproduce the above copyright notice,
   this list of conditions and the following disclaimer in the documentation
   and/or other materials provided with the distribution.

3. Neither the name of the copyright holder nor the names of its
   contributors may be used to endorse or promote products derived from
   this software without specific prior written permission.

THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE
FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL
DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR
SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER
CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY,
OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE
OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
```

## Torann (Noise Protocol Framework)

Used for `Noise_XX_25519_ChaChaPoly_SHA256` pairing and `Noise_IK_25519_ChaChaPoly_SHA256` reconnect on both platforms:
- Windows (`PhantomPad.Core`): NuGet package `Torann` `0.3.2`
- Android (`android/core`): Maven artifact `com.stonygrey:torann:0.3.2`
- Source: https://github.com/stonygrey/torann
- Verified from local NuGet `.nuspec` and Gradle `.pom` metadata: **MIT License**.

```text
MIT License

Copyright (c) 2026 Stony Grey LLC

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
COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR
IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
```

## Bouncy Castle (transitive dependency of Torann)

Pulled in transitively by Torann on both platforms:
- Windows: NuGet package `BouncyCastle.Cryptography` `2.7.0` (`https://www.bouncycastle.org/stable/nuget/csharp/website`) — verified in local `.nuspec` as **MIT License** (`Copyright © Legion of the Bouncy Castle Inc. 2000-2026`).
- Android: Maven artifact `org.bouncycastle:bcprov-jdk18on:1.86` (`https://github.com/bcgit/bc-java`) — verified in local `.pom` as **Bouncy Castle Licence** (`https://www.bouncycastle.org/licence.html`, an MIT-style permissive license).

```text
MIT License

Copyright (c) 2000-2026 The Legion of the Bouncy Castle Inc. (https://www.bouncycastle.org)

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND,
EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF
MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO
EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES
OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE,
ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER
DEALINGS IN THE SOFTWARE.
```

## Nefarius.ViGEm.Client (managed ViGEm client library)

Used by `PhantomPad.Windows` (`Nefarius.ViGEm.Client` `1.21.256`). Source: https://github.com/ViGEm/ViGEm.NET
- Verified in local NuGet `.nuspec`: **MIT License** (`Copyright © Nefarius Software Solutions e.U. 2017-2023`).

```text
MIT License

Copyright (c) 2017-2023 Nefarius Software Solutions e.U.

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
COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR
IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
```

## Other Runtime & Test Dependencies

| Package / Artifact | Version | Platform | License | Verification |
| --- | --- | --- | --- | --- |
| `org.jetbrains.kotlinx:kotlinx-serialization-json` | `1.9.0` | Android (`:core`) | Apache-2.0 | Verified from local Gradle `.pom` |
| `org.jetbrains.kotlin:kotlin-stdlib` | `2.1.20` (transitive via Torann) / Kotlin `2.2.10` plugin | Android | Unverified locally (typically Apache-2.0) | Listed in `torann-0.3.2.pom` and `libs.versions.toml` |
| `androidx.core:core-ktx` | `1.10.1` | Android (`:app`) | Unverified locally (typically Apache-2.0) | Listed in `android/gradle/libs.versions.toml` |
| `androidx.lifecycle:lifecycle-runtime-ktx` | `2.6.1` | Android (`:app`) | Unverified locally (typically Apache-2.0) | Listed in `android/gradle/libs.versions.toml` |
| `androidx.activity:activity-compose` | `1.8.0` | Android (`:app`) | Unverified locally (typically Apache-2.0) | Listed in `android/gradle/libs.versions.toml` |
| `androidx.compose:compose-bom` (UI, Graphics, Material3, Tooling) | `2026.02.01` | Android (`:app`) | Unverified locally (typically Apache-2.0) | Listed in `android/gradle/libs.versions.toml` |
| `junit:junit` | `4.13.2` | Android (test only) | Eclipse Public License 1.0 | Verified from local Gradle `.pom` |
| `androidx.test.ext:junit` | `1.1.5` | Android (`androidTest` only) | Unverified locally (typically Apache-2.0) | Listed in `android/gradle/libs.versions.toml` |
| `androidx.test.espresso:espresso-core` | `3.5.1` | Android (`androidTest` only) | Unverified locally (typically Apache-2.0) | Listed in `android/gradle/libs.versions.toml` |
| `Microsoft.NET.Test.Sdk` | `17.13.0` | Host (test only) | MIT (`© Microsoft Corporation`) | Verified from local NuGet `.nuspec` |
| `xunit` | `2.9.3` | Host (test only) | Apache-2.0 (`Copyright (C) .NET Foundation`) | Verified from local NuGet `.nuspec` |
| `xunit.runner.visualstudio` | `3.0.2` | Host (test only) | Apache-2.0 (`Copyright (C) .NET Foundation`) | Verified from local NuGet `.nuspec` |

The Windows host app (`PhantomPad.App`) is published self-contained against the Microsoft .NET 10 runtime, WPF, and Windows Forms (`net10.0-windows`).
