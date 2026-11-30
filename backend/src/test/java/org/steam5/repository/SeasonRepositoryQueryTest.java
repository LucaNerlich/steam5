package org.steam5.repository;

import org.springframework.data.jpa.repository.Modifying;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The claim loser bug needs two halves: the service re-reads after claiming (pinned by the
 * service test) and the bulk update clears the persistence context. The service test mocks
 * the repository, so without this assertion removing clearAutomatically keeps the suite
 * green while findById returns the stale managed ACTIVE instance again.
 */
class SeasonRepositoryQueryTest {

    @Test
    void claimForFinalizationClearsThePersistenceContext() throws Exception {
        final Method claim = SeasonRepository.class.getMethod("claimForFinalization", Long.class);
        final Modifying modifying = claim.getAnnotation(Modifying.class);

        assertTrue(modifying != null && modifying.clearAutomatically(),
                "claimForFinalization must clearAutomatically or the loser reads the stale row");
    }
}
