package org.steam5.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.steam5.domain.YearRewindSnapshot;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface YearRewindSnapshotRepository extends JpaRepository<YearRewindSnapshot, YearRewindSnapshot.Pk> {

    Optional<YearRewindSnapshot> findBySteamIdAndYear(String steamId, int year);

    List<YearRewindSnapshot> findBySteamIdAndYearIn(String steamId, Collection<Integer> years);

    boolean existsBySteamIdAndYear(String steamId, int year);

    List<YearRewindSnapshot> findByYear(int year);
}
