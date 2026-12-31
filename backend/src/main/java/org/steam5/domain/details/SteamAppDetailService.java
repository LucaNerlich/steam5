package org.steam5.domain.details;

import org.apache.commons.lang3.StringUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.steam5.repository.details.*;
import org.steam5.service.DomainCacheEvictor;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

@Service
@RequiredArgsConstructor
public class SteamAppDetailService {

    private final SteamAppDetailRepository repository;
    private final DeveloperRepository developerRepository;
    private final PublisherRepository publisherRepository;
    private final GenreRepository genreRepository;
    private final CategoryRepository categoryRepository;
    private final DomainCacheEvictor cacheEvictor;

    private static Iterable<JsonNode> safeArray(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<JsonNode> list = new ArrayList<>();
        for (JsonNode jsonNode : node) list.add(jsonNode);
        return list;
    }

    private static String asTextOrNull(JsonNode node, String field) {
        JsonNode f = node.path(field);
        return f.isMissingNode() || f.isNull() ? null : f.asText();
    }

    private static String normalizeToHttps(String url) {
        if (url == null) return null;
        final String trimmed = url.trim();
        if (trimmed.isEmpty()) return null;
        if (trimmed.startsWith("//")) return "https:" + trimmed;
        if (trimmed.startsWith("http://")) return "https://" + trimmed.substring(7);
        if (trimmed.startsWith("https://")) return trimmed;
        // Only http(s) sources are allowed; drop anything else (file:, ftp:, …)
        // so a non-HTTP URL can never reach the blurhash fetch pipeline.
        return null;
    }

    private static String joinDlcIds(JsonNode dlcArray) {
        if (dlcArray == null || !dlcArray.isArray() || dlcArray.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (JsonNode n : dlcArray) {
            if (!n.canConvertToLong()) continue;
            if (!sb.isEmpty()) sb.append(',');
            sb.append(n.asLong());
        }
        return sb.isEmpty() ? null : sb.toString();
    }

    /**
     * Reads one detail with every collection JSON serialization walks initialized
     * inside this read-only transaction, so callers can return the detached entity
     * with {@code open-in-view: false} set. Each collection loads through its own
     * query, batched by {@code hibernate.default_batch_fetch_size} — no cartesian
     * product like the join-fetching entity graph produced.
     */
    @Transactional(readOnly = true)
    public Optional<SteamAppDetail> findByAppId(final Long appId) {
        return repository.findByAppId(appId).map(SteamAppDetailService::initializeCollections);
    }

    /** Collection sibling of {@link #findByAppId(Long)}. */
    @Transactional(readOnly = true)
    public List<SteamAppDetail> findAllByAppIdIn(final Collection<Long> appIds) {
        return repository.findAllByAppIdIn(appIds).stream()
                .map(SteamAppDetailService::initializeCollections)
                .toList();
    }

    /**
     * Touches every lazy collection that serialization walks. Must be called
     * inside a transaction; after it returns, the entity is safe to detach and
     * serialize.
     */
    private static SteamAppDetail initializeCollections(final SteamAppDetail detail) {
        detail.getDevelopers().size();
        detail.getPublisher().size();
        detail.getGenres().size();
        detail.getCategories().size();
        detail.getScreenshots().size();
        detail.getMovies().size();
        return detail;
    }

    /**
     * Resolves each unique trimmed name to its entity, creating missing rows atomically with
     * an advisory lock plus INSERT-if-absent so concurrent upserts cannot race the unique
     * constraint and roll back the whole upsert.
     */
    private static <T> void addAllLookupOrCreate(final Collection<T> target,
                                                 final JsonNode array,
                                                 final Function<JsonNode, String> nameExtractor,
                                                 final Function<String, Optional<T>> find,
                                                 final Consumer<String> lock,
                                                 final Consumer<String> insertIfAbsent) {
        final Set<String> seen = new HashSet<>();
        for (final JsonNode node : safeArray(array)) {
            final String rawName = nameExtractor.apply(node);
            final String name = rawName == null ? null : rawName.trim();
            if (StringUtils.isBlank(name) || !seen.add(name.toLowerCase())) continue;
            final T entity = find.apply(name).orElseGet(() -> {
                lock.accept(name);
                insertIfAbsent.accept(name);
                return find.apply(name).orElseThrow();
            });
            target.add(entity);
        }
    }

    @Transactional
    public void upsertFromJson(final Long appId, final JsonNode data) {
        upsertFromJson(appId, data, true);
    }

    /**
     * @param clearReviewGameAggregates when true, clears the whole {@code review-game} cache after
     *                                  commit (single-app path). A bulk ingest passes false and
     *                                  clears once after the loop instead of once per app.
     */
    @Transactional
    public void upsertFromJson(final Long appId, final JsonNode data, final boolean clearReviewGameAggregates) {
        final Optional<SteamAppDetail> existing = repository.findById(appId);
        SteamAppDetail detail = existing.orElseGet(SteamAppDetail::new);
        detail.setAppId(appId);

        detail.setType(asTextOrNull(data, "type"));
        detail.setName(asTextOrNull(data, "name"));
        detail.setControllerSupport(asTextOrNull(data, "controller_support"));
        detail.setFree(data.path("is_free").asBoolean(false));
        detail.setDlc(joinDlcIds(data.path("dlc")));
        detail.setShortDescription(asTextOrNull(data, "short_description"));
        detail.setDetailedDescription(asTextOrNull(data, "detailed_description"));
        detail.setAboutTheGame(asTextOrNull(data, "about_the_game"));
        detail.setHeaderImage(asTextOrNull(data, "header_image"));
        detail.setCapsuleImage(asTextOrNull(data, "capsule_image"));
        detail.setWebsite(asTextOrNull(data, "website"));
        detail.setLegalNotice(asTextOrNull(data, "legal_notice"));

        JsonNode platforms = data.path("platforms");
        detail.setWindows(platforms.path("windows").asBoolean(false));
        detail.setMac(platforms.path("mac").asBoolean(false));
        detail.setLinux(platforms.path("linux").asBoolean(false));

        detail.setRecommendations(data.path("recommendations").path("total").asLong(0));
        detail.setReleaseDate(data.path("release_date").path("date").asText(null));
        detail.setBackgroundRaw(asTextOrNull(data, "background_raw"));

        // Price overview (one-to-one, shared primary key)
        JsonNode priceNode = data.path("price_overview");
        if (priceNode != null && priceNode.isObject()) {
            Price price = detail.getPriceOverview();
            if (price == null) {
                price = new Price();
            }
            price.setApp(detail);
            price.setCurrency(asTextOrNull(priceNode, "currency"));
            price.setInitial(priceNode.path("initial").asLong(0));
            price.setFinalAmount(priceNode.path("final").asLong(0));
            price.setDiscountPercent(priceNode.path("discount_percent").asInt(0));
            price.setInitialFormatted(asTextOrNull(priceNode, "initial_formatted"));
            price.setFinalFormatted(asTextOrNull(priceNode, "final_formatted"));
            detail.setPriceOverview(price);
        } else {
            detail.setPriceOverview(null);
        }

        // Clear children for a full refresh
        detail.getDevelopers().clear();
        detail.getPublisher().clear();
        detail.getGenres().clear();
        detail.getCategories().clear();
        detail.getMovies().clear();

        // Developers, publishers, categories, and genres all use atomic lookup-or-create.
        addAllLookupOrCreate(detail.getDevelopers(), data.path("developers"),
                node -> node.asText(null),
                developerRepository::findByNameIgnoreCase,
                developerRepository::lockByNameIgnoreCase,
                developerRepository::insertIfAbsent);
        addAllLookupOrCreate(detail.getPublisher(), data.path("publishers"),
                node -> node.asText(null),
                publisherRepository::findByNameIgnoreCase,
                publisherRepository::lockByNameIgnoreCase,
                publisherRepository::insertIfAbsent);
        addAllLookupOrCreate(detail.getCategories(), data.path("categories"),
                node -> node.path("description").asText(null),
                categoryRepository::findByDescriptionIgnoreCase,
                categoryRepository::lockByDescriptionIgnoreCase,
                categoryRepository::insertIfAbsent);
        addAllLookupOrCreate(detail.getGenres(), data.path("genres"),
                node -> node.path("description").asText(null),
                genreRepository::findByDescriptionIgnoreCase,
                genreRepository::lockByDescriptionIgnoreCase,
                genreRepository::insertIfAbsent);

        // Screenshots: update the existing rows in place by path_full so the blurhash
        // columns filled by BlurhashScreenshotsJob survive a details refresh.
        final Map<String, Screenshot> existingScreenshots = new LinkedHashMap<>();
        for (Screenshot screenshot : detail.getScreenshots()) {
            existingScreenshots.put(screenshot.getPathFull(), screenshot);
        }
        final Set<String> seenScreenshots = new HashSet<>();
        for (JsonNode ssNode : safeArray(data.path("screenshots"))) {
            final String thumb = normalizeToHttps(ssNode.path("path_thumbnail").asText(null));
            final String full = normalizeToHttps(ssNode.path("path_full").asText(null));
            if (StringUtils.isNoneBlank(thumb, full) && seenScreenshots.add(full)) {
                final Screenshot existingScreenshot = existingScreenshots.get(full);
                if (existingScreenshot == null) {
                    detail.getScreenshots().add(new Screenshot(null, detail, thumb, full, null, null, null, null));
                } else {
                    existingScreenshot.setPathThumbnail(thumb);
                }
            }
        }
        detail.getScreenshots().removeIf(screenshot -> !seenScreenshots.contains(screenshot.getPathFull()));

        // Movies
        for (JsonNode mvNode : safeArray(data.path("movies"))) {
            final String name = mvNode.path("name").asText(null);
            final String thumbnail = normalizeToHttps(mvNode.path("thumbnail").asText(null));
            String webm = mvNode.path("webm").path("max").asText(null);
            if (StringUtils.isBlank(webm)) {
                webm = mvNode.path("webm").path("480").asText(null);
            }
            webm = normalizeToHttps(webm);
            String mp4 = mvNode.path("mp4").path("max").asText(null);
            if (StringUtils.isBlank(mp4)) {
                mp4 = mvNode.path("mp4").path("480").asText(null);
            }
            mp4 = normalizeToHttps(mp4);
            final String dashAv1 = normalizeToHttps(mvNode.path("dash_av1").asText(null));
            final String dashH264 = normalizeToHttps(mvNode.path("dash_h264").asText(null));
            final String hlsH264 = normalizeToHttps(mvNode.path("hls_h264").asText(null));

            final boolean hasStream = StringUtils.isNotBlank(webm)
                    || StringUtils.isNotBlank(mp4)
                    || StringUtils.isNotBlank(dashAv1)
                    || StringUtils.isNotBlank(dashH264)
                    || StringUtils.isNotBlank(hlsH264);

            if (StringUtils.isNoneBlank(name, thumbnail) && hasStream) {
                detail.getMovies().add(new Movie(null, name, thumbnail, webm, mp4, dashAv1, dashH264, hlsH264, detail));
            }
        }

        // Persist only brand-new details. An entity loaded by findById is managed, so
        // dirty checking plus the children's cascade = ALL / orphanRemoval = true write
        // the same state at flush time. save() would merge a managed entity instead,
        // and that merge's collection replacement cannot handle the deferred
        // DelayedPostInsertIdentifier of the freshly added Screenshot/Movie rows (it
        // casts the identifier to Long -> ClassCastException).
        if (existing.isEmpty()) {
            repository.save(detail);
        }

        // Evict caches impacted by details updates — after commit, not inline: evicting while
        // the transaction is still open lets a concurrent reader miss the cache in the
        // evict-to-commit window and re-populate it from the pre-update rows, which then stick
        // for the cache's full TTL. Mirrors CommentService.evictCommentsForDayAfterCommit.
        evictAppDetailAfterCommit(appId, clearReviewGameAggregates);
    }

    private void evictAppDetailAfterCommit(long appId, boolean clearReviewGameAggregates) {
        DomainCacheEvictor.afterCommit(() -> {
            if (clearReviewGameAggregates) {
                cacheEvictor.evictAppDetail(appId);
            } else {
                cacheEvictor.evictAppDetailEntry(appId);
            }
        });
    }
}
