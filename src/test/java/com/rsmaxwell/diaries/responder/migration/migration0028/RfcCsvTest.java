package com.rsmaxwell.diaries.responder.migration.migration0028;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RfcCsvTest {
    @TempDir Path temp;
    @Test void quotedCommasQuotesAndNewlinesAreData() throws Exception {
        Path file=temp.resolve("a.csv");
        Files.writeString(file,"id,note\n\"84\",\"Line one,\n\"\"quoted\"\"\"\n",StandardCharsets.UTF_8);
        var rows=RfcCsv.read(file,List.of("id","note"));
        assertEquals(1,rows.size());
        assertEquals("Line one,\n\"quoted\"",rows.get(0).get("note"));
    }
    @Test void wrongHeaderOrUnclosedQuoteFails() throws Exception {
        Path file=temp.resolve("bad.csv");
        Files.writeString(file,"id,bad\n1,a\n");
        assertThrows(IllegalArgumentException.class,()->RfcCsv.read(file,List.of("id","note")));
        Files.writeString(file,"id,note\n1,\"never closed");
        assertThrows(IllegalArgumentException.class,()->RfcCsv.read(file,List.of("id","note")));
    }
    @Test void extraUnquotedQuoteFails() throws Exception {
        Path file=temp.resolve("bad.csv");Files.writeString(file,"id,note\n1,ab\"cd\n");
        assertThrows(IllegalArgumentException.class,()->RfcCsv.read(file,List.of("id","note")));
    }
}
