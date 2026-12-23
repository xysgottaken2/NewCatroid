/*
 * Catroid: An on-device visual programming system for Android devices
 * Copyright (C) 2010-2025 The Catrobat Team
 * (<http://developer.catrobat.org/credits>)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 *
 * An additional term exception under section 7 of the GNU Affero
 * General Public License, version 3, is available at
 * http://www.gnu.org/licenses/.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package org.catrobat.catroid.test.localweb

import org.catrobat.catroid.content.localweb.FileDocumentStore
import org.catrobat.catroid.content.localweb.HttpEngine
import org.catrobat.catroid.content.localweb.HttpServerEngine
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * Tests for the opt-in GPU compatibility fix (?newcatroid_gpu_fix=1): the
 * page bootstrap, the loader propagation shim and the worker injection. The
 * shim itself (clip-distance strip + BC texture fallback) lives in
 * res/raw/newcatroid_gpu_fix.js and is appended to every worker build -
 * its guards make it a no-op on engines that do not expose the symbols it
 * patches, so no reviewed-hash gate is required (unlike the alpha fix).
 *
 * Pure JVM (FileDocumentStore over a real temp directory + the real
 * HttpServerEngine over loopback).
 */
class GpuFixInjectionTest {
    private lateinit var root: File
    private lateinit var store: FileDocumentStore
    private lateinit var server: HttpServerEngine
    private var port = -1
    private val bootstrap = "self.gpuFixLoaded = true;"
    private val page = "<html><head></head><body></body></html>"

    @Before fun setUp() {
        root = java.nio.file.Files.createTempDirectory("gpu-fix").toFile()
        store = FileDocumentStore(root)
        File(root, "index.html").writeText(page)
        File(root, "loader.js").writeText("'use strict';\nself.onmessage = function () {};")
        File(root, "wgpu_worker.js").writeText("'use strict';\nself.unknownWorker = true;")
        File(root, "io_worker.js").writeText("self.io = true;")
        server = HttpServerEngine(
            storeProvider = { store },
            urlPrefixProvider = { "/game" },
            gpuFixScriptProvider = { bootstrap }
        )
        port = (server.start(0) as HttpServerEngine.Result.Success).port
    }

    @After fun tearDown() {
        server.stop()
        root.deleteRecursively()
    }

    @Test fun `exact opt-in injects page and loader independently of other flags`() {
        for (query in listOf("", "?newcatroid_gpu_fix=0", "?newcatroid_gpu_fix=true", "?newcatroid_alpha_fix=1")) {
            assertEquals(page, rawHttpRequest(port, "GET", "/game/index.html$query").bodyText())
        }
        val response = rawHttpRequest(port, "GET", "/game/index.html?newcatroid_gpu_fix=1")
        assertTrue(response.bodyText().contains("<script src=\"/game/__newcatroid_gpu_fix.js\"></script>"))
        val loader = rawHttpRequest(port, "GET", "/game/loader.js?newcatroid_gpu_fix=1")
        assertTrue(loader.bodyText().startsWith("'use strict';"))
        assertTrue(loader.bodyText().endsWith("\n$bootstrap\n"))
        assertEquals("self.io = true;", rawHttpRequest(port, "GET", "/game/io_worker.js?newcatroid_gpu_fix=1").bodyText())
    }

    @Test fun `gpu fix shim is appended to any worker build`() {
        // The shim guards every engine symbol it touches, so it is appended
        // to unreviewed workers too (guarded mode); only the alpha-test fix
        // keeps the hard reviewed-hash gate.
        val original = File(root, "wgpu_worker.js").readText()
        val served = rawHttpRequest(port, "GET", "/game/wgpu_worker.js?newcatroid_gpu_fix=1").bodyText()
        assertTrue(served.startsWith(original))
        assertTrue(served.endsWith("\n$bootstrap\n"))
    }

    @Test fun `script endpoint serves the shim and supports HEAD`() {
        val response = rawHttpRequest(port, "GET", "/game/${HttpEngine.GPU_FIX_PATH}")
        assertEquals(200, response.statusCode)
        assertEquals(bootstrap, response.bodyText())
        val head = rawHttpRequest(port, "HEAD", "/game/${HttpEngine.GPU_FIX_PATH}")
        assertEquals(200, head.statusCode)
        assertEquals(0, head.body.size)
        assertFalse(head.bodyText().isNotEmpty())
    }
}
