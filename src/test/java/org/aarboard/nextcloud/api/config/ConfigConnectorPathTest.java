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
package org.aarboard.nextcloud.api.config;

import java.util.List;
import org.aarboard.nextcloud.api.AuthenticationConfig;
import org.aarboard.nextcloud.api.FakeHttpServer;
import org.aarboard.nextcloud.api.ServerConfig;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Unit tests (no Nextcloud needed) for the app/key path checks of
 * {@link ConfigConnector}.
 */
public class ConfigConnectorPathTest {

    @Test
    public void validAppKeyPathsPassThrough() {
        assertEquals("files/max_chunk_size", ConfigConnector.requireValidAppKeyPath("files/max_chunk_size"));
        assertEquals("core/backgroundjobs.mode", ConfigConnector.requireValidAppKeyPath("core/backgroundjobs.mode"));
    }

    @Test
    public void invalidAppKeyPathsAreRejected() {
        for (String path : new String[]{null, "", "files", "files/", "/key", "a/b/c",
                "../../../cloud/users", "files/..", "./key", "files\\key/x", "files/a\\b"}) {
            try {
                ConfigConnector.requireValidAppKeyPath(path);
                fail("should reject " + path);
            } catch (IllegalArgumentException expected) {
                // ok
            }
        }
    }

    @Test
    public void craftedPathsNeverReachTheServer() throws Exception {
        try (FakeHttpServer server = new FakeHttpServer(
                ex -> FakeHttpServer.send(ex, 500, null, null))) {
            ConfigConnector cc = new ConfigConnector(new ServerConfig("127.0.0.1", false, server.port(),
                    new AuthenticationConfig("admin", "pw")));
            String[][] attempts = {{"../../../cloud", "users"}, {"files", "../x"}, {"..", "key"}};
            for (String[] a : attempts) {
                try {
                    cc.getAppConfigAppKeyValue(a[0], a[1]);
                    fail("should reject " + a[0] + "/" + a[1]);
                } catch (IllegalArgumentException expected) {
                    // ok
                }
            }
            for (String app : new String[]{"..", "", "a/b"}) {
                try {
                    cc.getAppConfigAppKeys(app);
                    fail("should reject app " + app);
                } catch (IllegalArgumentException expected) {
                    // ok
                }
            }
            try {
                cc.setAppConfigAppKeyValue("../../../cloud/users/bob", "x");
                fail("should reject");
            } catch (IllegalArgumentException expected) {
                // ok
            }
            List<FakeHttpServer.Recorded> requests = server.requests();
            assertTrue("no request may be sent, got " + requests.size(), requests.isEmpty());
        }
    }
}
