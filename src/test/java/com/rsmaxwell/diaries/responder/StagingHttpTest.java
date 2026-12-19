package com.rsmaxwell.diaries.responder;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.net.*;
import java.net.http.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import com.sun.net.httpserver.HttpServer;

class StagingHttpTest {
    @TempDir Path root;
    @Test void httpGetAndHeadCannotReadStagingIncludingEncodedAndCaseAliases() throws Exception {
        Files.createDirectory(root.resolve(".image-staging"));
        Files.writeString(root.resolve(".image-staging/private.part"),"private");
        Files.writeString(root.resolve("public.txt"),"public");
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/files",Responder.staticFileHandler("/files",root)); server.start();
        try(var client=HttpClient.newHttpClient()) {
            String base="http://127.0.0.1:"+server.getAddress().getPort()+"/files/";
            assertEquals(200,client.send(HttpRequest.newBuilder(URI.create(base+"public.txt")).build(),HttpResponse.BodyHandlers.discarding()).statusCode());
            for(String path:java.util.List.of(".image-staging/private.part","%2eimage-staging/private.part",".IMAGE-STAGING/private.part","a/../.image-staging/private.part",".image-staging%5cprivate.part"))
                for(String method:java.util.List.of("GET","HEAD")) {
                    var response=client.send(HttpRequest.newBuilder(URI.create(base+path)).method(method,HttpRequest.BodyPublishers.noBody()).build(),HttpResponse.BodyHandlers.ofString());
                    assertEquals(404,response.statusCode(),path); assertFalse(response.body().contains("private"));
                }
        } finally { server.stop(0); }
    }

    // 0092-FEAT: validators and caching headers; a revalidation that matches gets 304 with no body.
    @Test void imagesCarryValidatorsAndRevalidateWith304() throws Exception {
        Path file = root.resolve("public.png");
        Files.writeString(file, "image-bytes");
        Files.setLastModifiedTime(file, java.nio.file.attribute.FileTime.fromMillis(1_700_000_000_000L));
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/files",Responder.staticFileHandler("/files",root)); server.start();
        try(var client=HttpClient.newHttpClient()) {
            URI uri=URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/files/public.png");
            var first=client.send(HttpRequest.newBuilder(uri).build(),HttpResponse.BodyHandlers.ofString());
            assertEquals(200,first.statusCode());
            assertEquals("image-bytes",first.body());
            String etag=first.headers().firstValue("ETag").orElseThrow();
            String lastModified=first.headers().firstValue("Last-Modified").orElseThrow();
            assertEquals(Responder.STATIC_CACHE_CONTROL,first.headers().firstValue("Cache-Control").orElseThrow());
            assertEquals("Tue, 14 Nov 2023 22:13:20 GMT",lastModified);

            var byTag=client.send(HttpRequest.newBuilder(uri).header("If-None-Match",etag).build(),HttpResponse.BodyHandlers.ofString());
            assertEquals(304,byTag.statusCode());
            assertEquals("",byTag.body());
            var byDate=client.send(HttpRequest.newBuilder(uri).header("If-Modified-Since",lastModified).build(),HttpResponse.BodyHandlers.ofString());
            assertEquals(304,byDate.statusCode());

            Files.writeString(file, "replaced-image-bytes");
            var changed=client.send(HttpRequest.newBuilder(uri).header("If-None-Match",etag).build(),HttpResponse.BodyHandlers.ofString());
            assertEquals(200,changed.statusCode());
            assertEquals("replaced-image-bytes",changed.body());
            assertNotEquals(etag,changed.headers().firstValue("ETag").orElseThrow());
        } finally { server.stop(0); }
    }

    @Test void notModifiedFollowsRfc9110Precedence() {
        String etag=Responder.entityTag(10,2_000);
        assertTrue(Responder.notModified(etag,null,etag,2_000));
        assertTrue(Responder.notModified("\"x\", "+etag.substring(2),null,etag,2_000));
        assertTrue(Responder.notModified("*",null,etag,2_000));
        assertFalse(Responder.notModified("\"other\"",Responder.httpDate(5_000),etag,2_000), "If-None-Match wins");
        assertTrue(Responder.notModified(null,Responder.httpDate(2_999),etag,2_500));
        assertFalse(Responder.notModified(null,Responder.httpDate(1_000),etag,2_500));
        assertFalse(Responder.notModified(null,"not a date",etag,2_000));
        assertFalse(Responder.notModified(null,null,etag,2_000));
        assertEquals("Thu, 01 Jan 1970 00:00:02 GMT",Responder.httpDate(2_000));
    }
}

