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
package org.aarboard.nextcloud.api;

import java.io.File;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import org.aarboard.nextcloud.api.exception.NextcloudApiException;
import org.aarboard.nextcloud.api.provisioning.ProvisionConnector;
import org.aarboard.nextcloud.api.provisioning.UserData;
import org.aarboard.nextcloud.api.utils.ConnectorCommon;
import org.aarboard.nextcloud.api.utils.JsonAnswerParser;
import org.aarboard.nextcloud.api.utils.JsonVoidAnswer;
import org.aarboard.nextcloud.api.webdav.Folders;
import org.aarboard.nextcloud.api.webdav.pathresolver.NextcloudVersion;
import org.aarboard.nextcloud.api.webdav.pathresolver.WebDavPathResolverBuilder;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Regression tests for the 14.2.4 security fixes. They need no Nextcloud
 * server: an in-process {@link FakeHttpServer} plays the (malicious) server.
 */
public class SecurityHardeningTest {

    private static final String BEARER = "SECRET-BEARER-TOKEN";
    private static final String PASSWORD = "SECRET-PASSWORD";

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static AuthenticationConfig[] authConfigs() {
        return new AuthenticationConfig[]{
            new AuthenticationConfig(BEARER),
            new AuthenticationConfig("alice", PASSWORD)
        };
    }

    private static Folders folders(ServerConfig config) {
        Folders folders = new Folders(config);
        folders.setWebDavPathResolver(WebDavPathResolverBuilder.get(WebDavPathResolverBuilder.TYPE.FILES)
                .ofVersion(NextcloudVersion.get("31.0.0"))
                .withUserName("alice")
                .withBasePathSuffix("files")
                .build());
        return folders;
    }

    // ---------------------------------------------------------------------
    // Credentials must not follow a redirect to another host
    // ---------------------------------------------------------------------

    @Test
    public void crossHostRedirectDoesNotLeakCredentials() throws Exception {
        try (FakeHttpServer attacker = new FakeHttpServer(ex -> {
                    if (ex.getRequestHeaders().getFirst("Authorization") == null) {
                        ex.getResponseHeaders().add("WWW-Authenticate", "Basic realm=\"x\"");
                        FakeHttpServer.send(ex, 401, null, null);
                    } else {
                        FakeHttpServer.send(ex, 200, "application/json; charset=utf-8", FakeHttpServer.OCS_OK_JSON);
                    }
                });
             FakeHttpServer nextcloud = new FakeHttpServer(
                     ex -> FakeHttpServer.redirect(ex, "http://localhost:" + attacker.port() + "/steal"))) {

            for (AuthenticationConfig auth : authConfigs()) {
                ServerConfig config = new ServerConfig("127.0.0.1", false, nextcloud.port(), auth);

                try {
                    new ConnectorCommon(config)
                            .executeGet("ocs/v1.php/cloud/users", JsonAnswerParser.getInstance(JsonVoidAnswer.class))
                            .get();
                    fail("a redirect to another host must not be followed");
                } catch (ExecutionException expected) {
                    assertTrue(expected.getCause().getMessage(), expected.getCause().getMessage().contains("302"));
                }

                try {
                    folders(config).exists("x");
                } catch (NextcloudApiException ignored) {
                    // the 302 may surface as an error; what matters is where the credentials went
                }
            }
            for (FakeHttpServer.Recorded r : attacker.requests()) {
                fail("the other host received " + r.method + " " + r.uri + " with Authorization=" + r.authorization);
            }
        }
    }

    @Test
    public void sameServerRedirectIsStillFollowed() throws Exception {
        try (FakeHttpServer nextcloud = new FakeHttpServer(ex -> {
                    if (ex.getRequestURI().getPath().endsWith("/old")) {
                        FakeHttpServer.redirect(ex, "/ocs/v1.php/new?format=json");
                    } else {
                        FakeHttpServer.send(ex, 200, "application/json; charset=utf-8", FakeHttpServer.OCS_OK_JSON);
                    }
                })) {
            ServerConfig config = new ServerConfig("127.0.0.1", false, nextcloud.port(),
                    new AuthenticationConfig(BEARER));
            JsonVoidAnswer answer = new ConnectorCommon(config)
                    .executeGet("ocs/v1.php/old", JsonAnswerParser.getInstance(JsonVoidAnswer.class))
                    .get();
            assertEquals("ok", answer.getStatus());
            List<FakeHttpServer.Recorded> requests = nextcloud.requests();
            assertEquals(2, requests.size());
            assertEquals("Bearer " + BEARER, requests.get(1).authorization);
        }
    }

    // ---------------------------------------------------------------------
    // POST/PUT parameters (e.g. passwords) go in the body, not the URL
    // ---------------------------------------------------------------------

    @Test
    public void passwordsAreSentInTheBodyNotTheUrl() throws Exception {
        try (FakeHttpServer nextcloud = new FakeHttpServer(
                ex -> FakeHttpServer.send(ex, 200, "application/json; charset=utf-8", FakeHttpServer.OCS_OK_JSON))) {
            ServerConfig config = new ServerConfig("127.0.0.1", false, nextcloud.port(),
                    new AuthenticationConfig("admin", "admin-pw"));
            ProvisionConnector provision = new ProvisionConnector(config);

            provision.createUserAsync("bob", PASSWORD, Optional.empty(), Optional.empty(),
                    Optional.empty(), Optional.empty(), Collections.emptyList()).get();
            provision.editUserAsync("bob", UserData.PASSWORD, PASSWORD).get();

            List<FakeHttpServer.Recorded> requests = nextcloud.requests();
            assertEquals(2, requests.size());
            assertEquals("POST", requests.get(0).method);
            assertEquals("PUT", requests.get(1).method);
            for (FakeHttpServer.Recorded r : requests) {
                assertFalse("password in URL: " + r.uri, r.uri.contains(PASSWORD));
                assertTrue("JSON format must stay in the URL: " + r.uri, r.uri.contains("format=json"));
                String body = URLDecoder.decode(r.body, StandardCharsets.UTF_8.name());
                assertTrue("password missing from body: " + body, body.contains(PASSWORD));
            }
            assertTrue(URLDecoder.decode(requests.get(0).body, "UTF-8").contains("userid=bob"));
            assertTrue(URLDecoder.decode(requests.get(1).body, "UTF-8").contains("key=password"));
        }
    }

    // ---------------------------------------------------------------------
    // Downloads must stay inside the target directory
    // ---------------------------------------------------------------------

    private static String davResponse(String href, boolean directory) {
        return "<d:response><d:href>" + href + "</d:href><d:propstat><d:prop>"
                + (directory ? "<d:resourcetype><d:collection/></d:resourcetype>"
                             : "<d:resourcetype/><d:getcontentlength>7</d:getcontentlength>")
                + "</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>";
    }

    private static FakeHttpServer webdavServer(String fileHref) throws Exception {
        String base = "/remote.php/dav/files/alice/dir";
        return new FakeHttpServer(ex -> {
            if ("PROPFIND".equals(ex.getRequestMethod())) {
                FakeHttpServer.send(ex, 207, "application/xml",
                        "<?xml version=\"1.0\"?><d:multistatus xmlns:d=\"DAV:\">"
                        + davResponse(base + "/", true) + davResponse(base + "/" + fileHref, false)
                        + "</d:multistatus>");
            } else {
                FakeHttpServer.send(ex, 200, "application/octet-stream", "content");
            }
        });
    }

    @Test
    public void downloadFolderRejectsNamesThatEscapeTheDirectory() throws Exception {
        File root = tmp.newFolder("downloads");
        for (String evil : new String[]{"..%5C..%5Cpwned.txt", "..%5Cpwned.txt"}) {
            try (FakeHttpServer nextcloud = webdavServer(evil)) {
                ServerConfig config = new ServerConfig("127.0.0.1", false, nextcloud.port(),
                        new AuthenticationConfig("alice", PASSWORD));
                try {
                    folders(config).downloadFolder("dir", root.getPath());
                    fail("download of " + evil + " must be refused");
                } catch (NextcloudApiException expected) {
                    assertTrue(expected.getMessage(), expected.getMessage().contains("Refusing to download"));
                }
            }
        }
        assertFalse(new File(tmp.getRoot(), "pwned.txt").exists());
        assertFalse(new File(root, "pwned.txt").exists());
    }

    @Test
    public void downloadFolderStillDownloadsNormalFiles() throws Exception {
        File root = tmp.newFolder("downloads");
        try (FakeHttpServer nextcloud = webdavServer("report.txt")) {
            ServerConfig config = new ServerConfig("127.0.0.1", false, nextcloud.port(),
                    new AuthenticationConfig("alice", PASSWORD));
            folders(config).downloadFolder("dir", root.getPath());
        }
        File downloaded = new File(new File(root, "dir"), "report.txt");
        assertTrue(downloaded.exists());
        assertEquals("content", new String(Files.readAllBytes(downloaded.toPath()), StandardCharsets.UTF_8));
        String[] entries = new File(root, "dir").list();
        assertEquals(1, entries == null ? 0 : entries.length);
    }
}
