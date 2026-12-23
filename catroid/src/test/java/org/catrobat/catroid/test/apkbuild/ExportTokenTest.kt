/*
 * Catroid: An on-device visual programming system for Android devices
 * Copyright (C) 2010-2026 The Catrobat Team
 * (<http://developer.catrobat.org/credits>)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 *
 * An additional term exception under section 7 of the GNU Affero General
 * Public License, version 3, is available at
 * http://developer.catrobat.org/license_additional_term
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package org.catrobat.catroid.test.apkbuild

import com.reandroid.apk.ApkModule
import org.catrobat.catroid.apkbuild.ApkToolboxManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Regression tests for "save/export APK fails to compile".
 *
 * Cause: the export token was written to a temporary file that was deleted
 * inside `customizeApk`, while APKEditor only stores a *reference* to added
 * files and reads their content later, during `writeApk`. Every export
 * therefore failed with the generic "Build and optimization error!".
 */
class ExportTokenTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun fakeApk(file: File): File {
        ZipOutputStream(file.outputStream()).use { output ->
            output.putNextEntry(ZipEntry("keep.txt"))
            output.write("keep".toByteArray())
            output.closeEntry()
        }
        return file
    }

    private fun buildOptions(projectZip: File) = ApkToolboxManager.BuildOptions(
        appName = "App",
        packageName = "com.example.app",
        versionName = "1.0",
        versionCode = 1,
        orientation = "portrait",
        iconFile = null,
        projectZipFile = projectZip,
        excludedArches = emptyList(),
        excludedLibraries = emptyList(),
        allowedPermissions = emptyList()
    )

    @Test
    fun theTokenAssetNameIsTheOneTheExportedAppReads() {
        // MainMenuActivity reads this exact entry to decide whether the project
        // it unpacked earlier is still the project inside this APK.
        assertEquals("assets/standalone_export_token.txt", ApkToolboxManager.EXPORT_TOKEN_ASSET)
    }

    @Test
    fun theTokenFileOutlivesTheCallThatAddsIt() {
        val directory = temporaryFolder.newFolder()
        val module = ApkModule.loadApkFile(fakeApk(File(directory, "template.apk")))
        try {
            val tokenFile = ApkToolboxManager.writeExportToken(module, directory)

            assertNotNull("the token file has to be created", tokenFile)
            assertTrue(
                "the file must still exist: the archive reads it later, deleting it here " +
                    "made every export fail",
                tokenFile!!.exists()
            )
            assertTrue("the token is not empty", tokenFile.readText().isNotBlank())
            assertEquals(
                "the token has to be registered as an asset of the APK",
                ApkToolboxManager.EXPORT_TOKEN_ASSET,
                module.zipEntryMap.listInputSources()
                    .firstOrNull { it.name == ApkToolboxManager.EXPORT_TOKEN_ASSET }
                    ?.name
            )
            assertNotNull(
                "the entry has to be backed by the file on disk",
                module.zipEntryMap.getInputSource(ApkToolboxManager.EXPORT_TOKEN_ASSET)
            )
        } finally {
            module.close()
        }
    }

    @Test
    fun everyExportGetsItsOwnToken() {
        val directory = temporaryFolder.newFolder()
        // A file with that name must not be overwritten: the second export has to
        // pick a different name instead of clobbering the first one.
        File(directory, "token.txt").writeText("first")

        val module = ApkModule.loadApkFile(fakeApk(File(directory, "template.apk")))
        try {
            val tokenFileOne = ApkToolboxManager.writeExportToken(module, directory)
            val tokenFileTwo = ApkToolboxManager.writeExportToken(module, directory)

            assertNotNull(tokenFileOne)
            assertNotNull(tokenFileTwo)
            assertTrue(
                "two exports must not share one file name",
                tokenFileOne!!.absolutePath != tokenFileTwo!!.absolutePath
            )
            assertTrue(
                "each export carries its own token",
                tokenFileOne.readText() != tokenFileTwo.readText()
            )
            assertTrue(
                "the tokens live in their own directory",
                tokenFileOne.parentFile?.name == "export_tokens" &&
                    tokenFileTwo.parentFile?.name == "export_tokens"
            )
        } finally {
            module.close()
        }
    }

    @Test
    fun aFailedCustomizationLeavesAReasonForTheDialog() {
        val directory = temporaryFolder.newFolder()
        val broken = File(directory, "broken.apk")
        broken.writeText("this is not an apk")

        val result = ApkToolboxManager.customizeApk(
            broken.absolutePath,
            buildOptions(File(directory, "project.zip")),
            mutableListOf()
        )

        assertEquals("a non-APK cannot be customized", false, result)
        assertNotNull(
            "the dialog shows lastModifyError, so a failure must fill it",
            ApkToolboxManager.lastModifyError
        )
    }
}
