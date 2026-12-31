package org.steam5.web;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.steam5.domain.details.SteamAppDetail;
import org.steam5.domain.details.SteamAppDetailService;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/details")
public class SteamAppDetailController {

    private final SteamAppDetailService detailService;
    private final tools.jackson.databind.ObjectMapper objectMapper;

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, String>> indexJson() {
        final Map<String, String> links = new LinkedHashMap<>();
        links.put("self", "/api/details");
        links.put("byAppId", "/api/details/{appId}");
        return ResponseEntity.ok(links);
    }

    @GetMapping(produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> indexHtml() {
        final Map<String, String> links = new LinkedHashMap<>();
        links.put("self", "/api/details");
        links.put("byAppId", "/api/details/{appId}");
        return EndpointIndexHtml.response("Details Index", links, """
                  <div class="form">
                    <label for="appIdInput">App ID:</label>
                    <input id="appIdInput" type="number" min="1" placeholder="e.g. 570" />
                    <a id="goLink" href="#" class="button" target="_blank">Open details</a>
                    <div class="link"><code id="urlPreview">/api/details/{appId}</code></div>
                  </div>
                  <script>
                    (function(){
                      const input = document.getElementById('appIdInput');
                      const link = document.getElementById('goLink');
                      const preview = document.getElementById('urlPreview');
                      function update(){
                        const v = (input.value || '').trim();
                        const url = v ? `/api/details/${v}` : '#';
                        link.href = url;
                        preview.textContent = v ? url : '/api/details/{appId}';
                      }
                      input.addEventListener('input', update);
                      update();
                    })();
                  </script>
                """);
    }

    /**
     * Hash the serialized payload, not a sample of it: a 304 promises the representation is
     * unchanged, and any field the sampler skipped (descriptions, images, flags, extra media)
     * would otherwise keep answering 304 with a stale body after a re-ingest.
     */
    private String weakEtagForDetail(SteamAppDetail d) {
        return Etags.weakEtag(java.util.List.of(objectMapper.writeValueAsString(d)));
    }
    @GetMapping("/{appId}")
    @Transactional(readOnly = true)
    @Cacheable(value = "one-day", key = "#appId", unless = "#result == null || !#result.statusCode.is2xxSuccessful()")
    public ResponseEntity<SteamAppDetail> getDetails(@PathVariable("appId") Long appId) {
        final Optional<SteamAppDetail> detailOpt = detailService.findByAppId(appId);
        if (detailOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        final SteamAppDetail detail = detailOpt.get();

        final String etag = weakEtagForDetail(detail);
        return ResponseEntity.ok()
                .eTag(etag)
                .header("Cache-Control", "public, s-maxage=86400, max-age=3600")
                .body(detail);
    }

}


