/*
 * NewCatroid GPU compatibility fix for PlayGTA5-family workers.
 * ?newcatroid_gpu_fix=1 is an opt-in, independent of the diagnostics and of
 * the scalar alpha-test fix.
 *
 * Two documented mobile failure modes are addressed. Both show as a black
 * 3D world while the HUD, audio and input keep working (both reproduced in
 * Chrome and in the WebView, and both fixed natively by other Android ports
 * of the same engine):
 *
 * 1. Clip distances: the engine's shaders write @builtin(clip_distances)
 *    (cables, particles, clouds, the DOF variants, vehicle parts). Some
 *    Vulkan drivers (Adreno) lose the GPU device as soon as a pipeline uses
 *    clip distances. The shim strips the builtin from every shader text and
 *    neutralizes reads to 1.0 (geometry very close to the camera may not be
 *    clipped, which is invisible next to a black screen).
 *
 * 2. BC textures: the game's textures are BC1-BC7 compressed (D3D
 *    heritage). GPUs without texture-compression-bc cannot create those
 *    textures at all (most Mali and other mobile GPUs), so every texture is
 *    invalid and the world renders black. The shim decodes BC1-BC5 on the
 *    CPU into rgba8/r8/rg8 textures. BC6H/BC7 get a solid placeholder for
 *    now and are counted in the log so the missing decoders are visible.
 *
 * The appended script shares the worker's lexical environment. Every engine
 * symbol it touches is wrapped only when it exists (typeof guarded) and
 * unknown calls are always forwarded unchanged, so an unreviewed engine
 * build degrades to "no shim" instead of a broken worker. The shader-text
 * transform is engine agnostic.
 */
(function () {
    'use strict';

    var flag = 'newcatroid_gpu_fix';
    if (new URLSearchParams(self.location.search).get(flag) !== '1') return;

    if (/\/wgpu_worker\.js$/.test(self.location.pathname)) {
        var gfixStats = {
            enabled: true,
            shadersStripped: 0,
            clipMembersRemoved: 0,
            bcRemaps: 0,
            decodedUploads: 0,
            decodedBlocks: 0,
            bc6hPlaceholders: 0,
            bc7Placeholders: 0,
            decodeErrors: 0,
            wrapped: '',
            firstError: ''
        };
        self.__newcatroidGpuFix = gfixStats;

        // ---------------------------------------------------------- clip fix
        // Engine agnostic: rewrites WGSL text before any createShaderModule.
        function gfixStripClip(code) {
            var names = {};
            var nameRe = /@builtin\(\s*clip_distances\s*\)\s*([A-Za-z_]\w*)\s*:/g;
            var m;
            while ((m = nameRe.exec(code)) !== null) names[m[1]] = true;
            var keys = Object.keys(names);
            if (!keys.length) return code;
            var out = code;
            for (var k = 0; k < keys.length; k++) {
                var n = keys[k];
                var esc = n.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
                // 1) struct member: @builtin(clip_distances) name: array<f32, N>,?
                out = out.replace(
                    new RegExp('@builtin\\(\\s*clip_distances\\s*\\)\\s*' + esc + '\\s*:\\s*array\\s*<\\s*f32\\s*,\\s*\\d+\\s*>\\s*,?', 'g'),
                    function () { gfixStats.clipMembersRemoved++; return ''; }
                );
                // 2) writes: out.name[i] = ...; and whole-array writes out.name = ...;
                out = out.replace(
                    new RegExp('[A-Za-z_][\\w]*\\s*\\.\\s*' + esc + '\\s*(?:\\[[^\\]]*\\])?\\s*=(?!=)[^;]*;', 'g'),
                    ''
                );
                // 3) reads left over (bare or dotted) become the constant 1.0
                out = out.replace(
                    new RegExp('([A-Za-z_][\\w]*\\s*\\.\\s*)?' + esc + '\\s*\\[[^\\]]*\\]', 'g'),
                    '1.0'
                );
            }
            gfixStats.shadersStripped++;
            return out;
        }

        try {
            var gfixOriginalCreateShaderModule = GPUDevice.prototype.createShaderModule;
            GPUDevice.prototype.createShaderModule = function (descriptor) {
                try {
                    if (descriptor && typeof descriptor.code === 'string' &&
                        descriptor.code.indexOf('@builtin(clip_distances)') !== -1) {
                        descriptor = Object.assign({}, descriptor, { code: gfixStripClip(descriptor.code) });
                    }
                } catch (e) {
                    if (!gfixStats.firstError) gfixStats.firstError = 'clip strip: ' + e;
                }
                return gfixOriginalCreateShaderModule.call(this, descriptor);
            };
            gfixStats.wrapped += 'shaderModule ';
        } catch (e) {
            if (!gfixStats.firstError) gfixStats.firstError = 'shaderModule wrap: ' + e;
        }

        // ----------------------------------------------------------- BC fix
        var gfixBcNeeded = null;
        function gfixBcFallbackNeeded() {
            if (gfixBcNeeded === null) {
                try {
                    gfixBcNeeded = !(device && device.features && device.features.has('texture-compression-bc'));
                } catch (e) {
                    gfixBcNeeded = false;
                }
                if (gfixBcNeeded && typeof logLine === 'function') {
                    logLine('[gpu-fix] texture-compression-bc missing: decoding BC textures on the CPU');
                }
            }
            return gfixBcNeeded;
        }

        // Original bc format -> uncompressed format + optional srgb view swap.
        var GFIX_BC_MAP = {
            'bc1-rgba-unorm': ['rgba8unorm', ['rgba8unorm-srgb']],
            'bc1-rgba-unorm-srgb': ['rgba8unorm-srgb', ['rgba8unorm']],
            'bc2-rgba-unorm': ['rgba8unorm', ['rgba8unorm-srgb']],
            'bc2-rgba-unorm-srgb': ['rgba8unorm-srgb', ['rgba8unorm']],
            'bc3-rgba-unorm': ['rgba8unorm', ['rgba8unorm-srgb']],
            'bc3-rgba-unorm-srgb': ['rgba8unorm-srgb', ['rgba8unorm']],
            'bc4-r-unorm': ['r8unorm', null],
            'bc5-rg-unorm': ['rg8unorm', null],
            'bc6h-rgb-ufloat': ['rgba16float', null],
            'bc7-rgba-unorm': ['rgba8unorm', ['rgba8unorm-srgb']],
            'bc7-rgba-unorm-srgb': ['rgba8unorm-srgb', ['rgba8unorm']]
        };

        var gfixOriginalMapFormat = (typeof mapFormat === 'function') ? mapFormat : null;
        if (gfixOriginalMapFormat) {
            mapFormat = function (f, bind) {
                var m = gfixOriginalMapFormat(f, bind);
                try {
                    if (!m || !m.format || m.format.indexOf('bc') !== 0) return m;
                    if (!gfixBcFallbackNeeded()) return m;
                    var mapped = GFIX_BC_MAP[m.format];
                    if (!mapped) return m;
                    gfixStats.bcRemaps++;
                    return { format: mapped[0], views: mapped[1] || undefined, a8: m.a8 };
                } catch (e) {
                    return m;
                }
            };
            gfixStats.wrapped += 'mapFormat ';
        }

        var gfixOriginalCreateTexture = (typeof createTexture === 'function') ? createTexture : null;
        if (gfixOriginalCreateTexture && gfixOriginalMapFormat) {
            createTexture = function () {
                var originalFormat = '';
                try {
                    var om = gfixOriginalMapFormat(arguments[7], arguments[8]);
                    originalFormat = (om && om.format) || '';
                } catch (e) { /* keep empty */ }
                var result = gfixOriginalCreateTexture.apply(this, arguments);
                try {
                    if (originalFormat.indexOf('bc') === 0 && gfixBcNeeded === true && objs && objs.get) {
                        var o = objs.get(arguments[0]);
                        if (o) o.swBc = originalFormat;
                    }
                } catch (e) { /* ignore */ }
                return result;
            };
            gfixStats.wrapped += 'createTexture ';
        }

        // ---- block decoders (out: 16 texels RGBA) ----
        function gfixRgb565(v, out, o) {
            var r = (v >> 11) & 31, g = (v >> 5) & 63, b = v & 31;
            out[o] = (r * 255 / 31 + 0.5) | 0;
            out[o + 1] = (g * 255 / 63 + 0.5) | 0;
            out[o + 2] = (b * 255 / 31 + 0.5) | 0;
        }

        function gfixBc1Color(src, off, forceFour, out) {
            var c0 = src[off] | (src[off + 1] << 8);
            var c1 = src[off + 2] | (src[off + 3] << 8);
            var bits = (src[off + 4] | (src[off + 5] << 8) | (src[off + 6] << 16) | (src[off + 7] << 24)) >>> 0;
            var pal = new Uint8Array(16);
            gfixRgb565(c0, pal, 0);
            gfixRgb565(c1, pal, 4);
            pal[3] = 255; pal[7] = 255;
            if (forceFour || c0 > c1) {
                for (var c = 0; c < 3; c++) {
                    pal[8 + c] = ((2 * pal[c] + pal[4 + c] + 1) / 3) | 0;
                    pal[12 + c] = ((pal[c] + 2 * pal[4 + c] + 1) / 3) | 0;
                }
                pal[11] = 255; pal[15] = 255;
            } else {
                for (var c2 = 0; c2 < 3; c2++) pal[8 + c2] = ((pal[c2] + pal[4 + c2] + 1) / 2) | 0;
                pal[11] = 255;
                // palette 3 stays (0,0,0,0)
            }
            for (var i = 0; i < 16; i++) {
                var idx = (bits >>> (i * 2)) & 3;
                out[i * 4] = pal[idx * 4];
                out[i * 4 + 1] = pal[idx * 4 + 1];
                out[i * 4 + 2] = pal[idx * 4 + 2];
                out[i * 4 + 3] = pal[idx * 4 + 3];
            }
        }

        function gfixBc4Alpha(src, off, out) {
            var a0 = src[off], a1 = src[off + 1];
            var pal = new Uint8Array(8);
            pal[0] = a0; pal[1] = a1;
            if (a0 > a1) {
                for (var i = 1; i <= 6; i++) pal[1 + i] = (((7 - i) * a0 + i * a1 + 3) / 7) | 0;
            } else {
                for (var j = 1; j <= 4; j++) pal[1 + j] = (((5 - j) * a0 + j * a1 + 2) / 5) | 0;
                pal[6] = 0; pal[7] = 255;
            }
            for (var t = 0; t < 16; t++) {
                var bit = t * 3, v = 0;
                for (var b = 0; b < 3; b++) {
                    v |= ((src[off + 2 + ((bit + b) >> 3)] >> ((bit + b) & 7)) & 1) << b;
                }
                out[t] = pal[v];
            }
        }

        // Decodes one BC-subresource upload into uncompressed texels.
        // fmt: original bc format; returns { data, bpr } or null.
        function gfixDecodeBc(fmt, src, srcOff, size, w, h, d, bpr, rowsPerImage) {
            var isBc1 = fmt.indexOf('bc1') === 0;
            var isBc2 = fmt.indexOf('bc2') === 0;
            var isBc3 = fmt.indexOf('bc3') === 0;
            var isBc4 = fmt.indexOf('bc4') === 0;
            var isBc5 = fmt.indexOf('bc5') === 0;
            var isBc6 = fmt.indexOf('bc6') === 0;
            var isBc7 = fmt.indexOf('bc7') === 0;
            if (!(isBc1 || isBc2 || isBc3 || isBc4 || isBc5 || isBc6 || isBc7)) return null;
            var blockSize = (isBc1 || isBc4) ? 8 : 16;
            var dstBpt = isBc4 ? 1 : isBc5 ? 2 : isBc6 ? 8 : 4;
            var dstBpr = w * dstBpt;
            var out = new Uint8Array(dstBpr * h * d);
            var colorBlock = new Uint8Array(64);
            var alphaA = new Uint8Array(16);
            var alphaB = new Uint8Array(16);
            var blockCols = Math.ceil(w / 4), blockRows = Math.ceil(h / 4);
            for (var l = 0; l < d; l++) {
                var layerSrc = srcOff + l * rowsPerImage * bpr;
                var layerDst = l * h * dstBpr;
                for (var by = 0; by < blockRows; by++) {
                    for (var bx = 0; bx < blockCols; bx++) {
                        var off = layerSrc + by * bpr + bx * blockSize;
                        if (off + blockSize > srcOff + size) return null;
                        var baseX = bx * 4, baseY = by * 4;
                        if (isBc6) {
                            gfixStats.bc6hPlaceholders++;
                        } else if (isBc7) {
                            gfixStats.bc7Placeholders++;
                        } else if (isBc4) {
                            gfixBc4Alpha(src, off, alphaA);
                        } else if (isBc5) {
                            gfixBc4Alpha(src, off, alphaA);
                            gfixBc4Alpha(src, off + 8, alphaB);
                        } else if (isBc2) {
                            gfixBc1Color(src, off + 8, true, colorBlock);
                            for (var ai = 0; ai < 16; ai++) {
                                var av = src[off + (ai >> 1)];
                                colorBlock[ai * 4 + 3] = ((av >> ((ai & 1) * 4)) & 15) * 17;
                            }
                        } else if (isBc3) {
                            gfixBc1Color(src, off + 8, true, colorBlock);
                            gfixBc4Alpha(src, off, alphaA);
                            for (var ci = 0; ci < 16; ci++) colorBlock[ci * 4 + 3] = alphaA[ci];
                        } else {
                            gfixBc1Color(src, off, false, colorBlock);
                        }
                        gfixStats.decodedBlocks++;
                        for (var py = 0; py < 4; py++) {
                            var ty = baseY + py;
                            if (ty >= h) break;
                            for (var px = 0; px < 4; px++) {
                                var tx = baseX + px;
                                if (tx >= w) break;
                                var di = layerDst + ty * dstBpr + tx * dstBpt;
                                var si = (py * 4 + px) * 4;
                                if (isBc4) {
                                    out[di] = alphaA[py * 4 + px];
                                } else if (isBc5) {
                                    out[di] = alphaA[py * 4 + px];
                                    out[di + 1] = alphaB[py * 4 + px];
                                } else if (isBc6) {
                                    out[di] = 0x00; out[di + 1] = 0x38;
                                    out[di + 2] = 0x00; out[di + 3] = 0x38;
                                    out[di + 4] = 0x00; out[di + 5] = 0x38;
                                    out[di + 6] = 0x00; out[di + 7] = 0x3C;
                                } else if (isBc7) {
                                    out[di] = 128; out[di + 1] = 128;
                                    out[di + 2] = 128; out[di + 3] = 255;
                                } else {
                                    out[di] = colorBlock[si];
                                    out[di + 1] = colorBlock[si + 1];
                                    out[di + 2] = colorBlock[si + 2];
                                    out[di + 3] = colorBlock[si + 3];
                                }
                            }
                        }
                    }
                }
            }
            return { data: out, bpr: dstBpr };
        }

        var gfixOriginalUploadTexture = (typeof uploadTexture === 'function') ? uploadTexture : null;
        if (gfixOriginalUploadTexture) {
            uploadTexture = function (id, mip, slice, x, y, z, w, h, d, bytesPerRow, rowsPerImage, size, dataOff) {
                var o = null;
                try { o = (objs && objs.get) ? objs.get(id) : null; } catch (e) { o = null; }
                if (!gfixBcNeeded || !o || !o.swBc) {
                    return gfixOriginalUploadTexture.apply(this, arguments);
                }
                try {
                    var decoded = gfixDecodeBc(o.swBc, u8, dataOff, size, w, h, d, bytesPerRow, rowsPerImage);
                    if (!decoded) {
                        return gfixOriginalUploadTexture.apply(this, arguments);
                    }
                    if (usedInEncoder && usedInEncoder.has && usedInEncoder.has(o)) flush('texture upload');
                    markColorDirty(o);
                    var three = o.desc.dimension === '3d';
                    var origin = { x: x, y: y, z: three ? z : slice };
                    device.queue.writeTexture({ texture: o.tex, mipLevel: mip, origin: origin }, decoded.data,
                        { bytesPerRow: decoded.bpr, rowsPerImage: h }, { width: w, height: h, depthOrArrayLayers: d });
                    gfixStats.decodedUploads++;
                } catch (e) {
                    gfixStats.decodeErrors++;
                    if (!gfixStats.firstError) gfixStats.firstError = 'decode: ' + e;
                    return gfixOriginalUploadTexture.apply(this, arguments);
                }
            };
            gfixStats.wrapped += 'uploadTexture ';
        }

        console.info('[NewCatroid] GPU compatibility fix installed (' + gfixStats.wrapped.trim() + ')');
        return;
    }

    // Page / loader side: propagate just this option to the spawned game
    // workers. Do not wrap messages, transfer lists, input or I/O workers.
    if (typeof self.Worker !== 'function') return;
    var gfixTargetName = typeof document === 'undefined' ? 'wgpu_worker.js' : 'loader.js';
    self.Worker = new Proxy(self.Worker, {
        construct: function (target, args, newTarget) {
            var forwarded = args.slice();
            var url = new URL(String(args[0]), self.location.href);
            if (url.origin === self.location.origin && url.pathname.endsWith('/' + gfixTargetName)) {
                url.searchParams.set(flag, '1');
                forwarded[0] = url.href;
            }
            return Reflect.construct(target, forwarded, newTarget);
        }
    });
})();
