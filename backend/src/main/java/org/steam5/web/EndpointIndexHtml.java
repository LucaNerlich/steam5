package org.steam5.web;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.util.Map;

final class EndpointIndexHtml {

    private EndpointIndexHtml() {
    }

    static ResponseEntity<String> response(final String title, final Map<String, String> links) {
        return response(title, links, "");
    }

    static ResponseEntity<String> response(final String title, final Map<String, String> links, final String extraHtml) {
        final StringBuilder items = new StringBuilder();
        links.forEach((name, path) -> items.append("  <li><a href=\"").append(path).append("\">")
                .append(name).append("</a> <code>GET ").append(path).append("</code></li>\n"));
        final String html = """
                <!doctype html>
                <html lang="en">
                <head>
                  <meta charset="utf-8" />
                  <meta name="viewport" content="width=device-width, initial-scale=1" />
                  <title>%s</title>
                  <style>
                    body{font-family:system-ui,-apple-system,Segoe UI,Roboto,Ubuntu,Cantarell,Noto Sans,sans-serif;padding:20px;line-height:1.5}
                    h1{margin-top:0}
                    ul{padding-left:18px}
                    code{background:#f4f4f4;padding:2px 6px;border-radius:4px}
                    .form{margin-top:16px}
                    input[type=number]{padding:6px 8px;font-size:14px;width:200px}
                    button, a.button{display:inline-block;margin-left:8px;padding:6px 10px;background:#0b5fff;color:#fff;text-decoration:none;border:none;border-radius:4px;cursor:pointer}
                    a.button:visited{color:#fff}
                    .link{margin-top:10px}
                  </style>
                </head>
                <body>
                  <h1>%s</h1>
                  <ul>
                %s  </ul>
                %s</body>
                </html>
                """.formatted(title, title, items, extraHtml);
        return ResponseEntity.ok().contentType(MediaType.TEXT_HTML).body(html);
    }
}
