/*
 * Copyright (C) 2026 a.schild
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package org.aarboard.nextcloud.api.webdav;

import java.io.File;
import org.aarboard.nextcloud.api.exception.NextcloudApiException;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Unit tests (no server needed) for the download file-name checks.
 */
public class LocalDownloadPathsTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void plainNamesAreSafe() {
        assertTrue(LocalDownloadPaths.isSafeName("report.pdf"));
        assertTrue(LocalDownloadPaths.isSafeName("..hidden"));
        assertTrue(LocalDownloadPaths.isSafeName("a..b"));
        assertTrue(LocalDownloadPaths.isSafeName("Ünïcødé name.txt"));
    }

    @Test
    public void traversalNamesAreRejected() {
        for (String name : new String[]{null, "", ".", "..", "../x", "..\\..\\x", "a/b", "a\\b", "/etc/passwd"}) {
            assertFalse("should reject " + name, LocalDownloadPaths.isSafeName(name));
        }
    }

    @Test
    public void resolveChildStaysInsideDirectory() throws Exception {
        File dir = tmp.newFolder("dl");
        assertEquals(new File(dir, "file.txt"), LocalDownloadPaths.resolveChild(dir, "file.txt"));
        for (String name : new String[]{"..", "..\\..\\evil.txt", "../evil.txt"}) {
            try {
                LocalDownloadPaths.resolveChild(dir, name);
                fail("should reject " + name);
            } catch (NextcloudApiException expected) {
                // ok
            }
        }
    }

    @Test
    public void lastSegment() {
        assertEquals("file.txt", LocalDownloadPaths.lastSegment("a/b/file.txt"));
        assertEquals("folder", LocalDownloadPaths.lastSegment("a/folder/"));
        assertEquals("only", LocalDownloadPaths.lastSegment("only"));
    }
}
