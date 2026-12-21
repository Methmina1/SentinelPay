package com.sentinelpay.backend.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SecurityErrorWriterTests {

    @Test
    void writesSafeJsonForMaliciousPathAndControlChars() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        SecurityErrorWriter writer = new SecurityErrorWriter(objectMapper);

        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);
        StringWriter bodyWriter = new StringWriter();
        when(request.getRequestURI()).thenReturn("/api/test?x=<img src=x onerror=alert(1)>\u0007");
        when(response.getWriter()).thenReturn(new PrintWriter(bodyWriter));

        writer.write(request, response, 401, "Bad\u0000\"msg\"\n<script>alert(1)</script>");

        verify(response).setStatus(401);
        verify(response).setContentType("application/json");

        String json = bodyWriter.toString();
        Map<?, ?> parsed = objectMapper.readValue(json, Map.class);

        assertEquals(401, ((Number) parsed.get("status")).intValue());
        assertEquals("Unauthorized", parsed.get("error"));
        assertEquals("Bad\u0000\"msg\"\n<script>alert(1)</script>", parsed.get("message"));
        assertEquals("/api/test?x=<img src=x onerror=alert(1)>\u0007", parsed.get("path"));
        assertNotNull(parsed.get("timestamp"));

        // Response is valid JSON with attacker-controlled values safely encoded as JSON strings.
        assertTrue(json.startsWith("{"));
        assertTrue(json.endsWith("}"));
        // Control characters must not appear raw (Jackson escapes them).
        assertFalse(json.contains("\u0000"));
        assertFalse(json.contains("\u0007"));
        assertFalse(json.indexOf('\n') >= 0 && json.indexOf('\n') < json.lastIndexOf('}'));
        // Quotes are JSON-escaped, so the payload cannot break out of the JSON string.
        assertTrue(json.contains("\\\"msg\\\""));
    }
}
