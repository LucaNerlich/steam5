package org.steam5.web;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.quartz.Scheduler;
import org.steam5.domain.details.SteamAppDetailService;
import org.steam5.repository.GuessRepository;
import org.steam5.repository.ReviewGamePickRepository;
import org.steam5.repository.SteamAppReviewsRepository;
import org.steam5.service.ReviewGameStateService;
import tools.jackson.databind.ObjectMapper;

import static org.mockito.Mockito.mock;

final class ReviewGameStateControllerFixture {
    final ReviewGameStateService service = mock(ReviewGameStateService.class);
    final SteamAppDetailService detailService = mock(SteamAppDetailService.class);
    final GuessRepository guessRepository = mock(GuessRepository.class);
    final SteamAppReviewsRepository reviewsRepository = mock(SteamAppReviewsRepository.class);
    final ReviewGamePickRepository pickRepository = mock(ReviewGamePickRepository.class);
    final Scheduler scheduler = mock(Scheduler.class);
    final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
    final ReviewGameStateController controller = new ReviewGameStateController(
            service, detailService, guessRepository, reviewsRepository, pickRepository,
            scheduler, meterRegistry, new ObjectMapper());
}
