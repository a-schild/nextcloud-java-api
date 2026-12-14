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
import java.io.IOException;
import org.aarboard.nextcloud.api.exception.NextcloudApiException;

/**
 * Turns names that come from the server (WebDAV listings) or from a remote
 * path into local file names for downloads, making sure the result stays
 * inside the local download directory.
 * <p>
 * Sardine URL-decodes the names in a listing, so a malicious or compromised
 * server can send a name such as {@code ..%5C..%5Cevil} which arrives as
 * {@code ..\..\evil}; on Windows that would otherwise be written outside the
 * download directory.
 *
 * @author a.schild
 */
final class LocalDownloadPaths {

    private LocalDownloadPaths() {
    }

    /**
     * @param directory the local directory the entry must be created in
     * @param name      a single file or folder name, as received from the server
     * @return the local file for {@code name} inside {@code directory}
     * @throws NextcloudApiException if the name is not a plain single name or
     *                               would resolve outside {@code directory}
     */
    static File resolveChild(File directory, String name) {
        if (!isSafeName(name)) {
            throw new NextcloudApiException("Refusing to download '" + name
                    + "': not a plain file or folder name, it could be written outside the download directory");
        }
        File child = new File(directory, name);
        try {
            String dir = directory.getCanonicalPath();
            String target = child.getCanonicalPath();
            if (!target.startsWith(dir.endsWith(File.separator) ? dir : dir + File.separator)) {
                throw new NextcloudApiException("Refusing to download '" + name
                        + "': it resolves outside the download directory " + dir);
            }
        } catch (IOException e) {
            throw new NextcloudApiException(e);
        }
        return child;
    }

    /**
     * @param name a file or folder name
     * @return true if the name is a single path element on every platform:
     *         not empty, not {@code .} or {@code ..}, and free of the path
     *         separators {@code /} and {@code \}. Anything else that would
     *         still escape (e.g. a Windows drive prefix) is caught by the
     *         canonical-path check in {@link #resolveChild}.
     */
    static boolean isSafeName(String name) {
        return name != null && !name.isEmpty()
                && !".".equals(name) && !"..".equals(name)
                && name.indexOf('/') < 0 && name.indexOf('\\') < 0;
    }

    /**
     * @param remotePath a remote path such as {@code folder/file.txt}
     * @return its last non-empty element
     */
    static String lastSegment(String remotePath) {
        String[] segments = remotePath.split("/");
        for (int i = segments.length - 1; i >= 0; i--) {
            if (!segments[i].isEmpty()) {
                return segments[i];
            }
        }
        return "";
    }
}
