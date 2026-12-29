package org.steam5.job;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.springframework.stereotype.Component;
import org.steam5.domain.User;
import org.steam5.repository.UserRepository;
import org.steam5.service.BlurhashService;

import java.util.Optional;

@Component
@Slf4j
@DisallowConcurrentExecution
@RequiredArgsConstructor
public class BlurhashAvatarJob extends SteamJob {

    private final BlurhashService service;
    private final UserRepository userRepository;

    @Override
    protected void executeJob(final JobExecutionContext context) throws JobExecutionException {
        final Object steamIdObj = context.getMergedJobDataMap() != null ? context.getMergedJobDataMap().get("steamId") : null;
        if (steamIdObj == null) {
            log.error("SteamId job data parameter is missing");
            throw new JobExecutionException("SteamId job data parameter is missing");
        }
        final String steamId = String.valueOf(steamIdObj);
        final int encoded = encodeForSteamId(steamId);
        log.info("Targeted BlurhashAvatarJob finished for steamId={} encoded={}", steamId, encoded);
    }

    public int encodeForSteamId(final String steamId) {
        final Optional<User> userOptional = userRepository.findById(steamId);
        if (userOptional.isEmpty()) {
            log.error("User not found for steamId {}", steamId);
            return 0;
        }
        final User user = userOptional.get();
        final String avatar = user.getAvatar();
        final String avatarFull = user.getAvatarFull();
        int encoded = 0;

        if (StringUtils.isNotBlank(avatar)) {
            encoded += BlurhashJobSupport.encode(
                    () -> service.readAndEncode(avatar, BlurhashService.Type.THUMBNAIL),
                    enc -> userRepository.updateAvatarBlurhash(steamId, enc.hash(), enc.dataUrl()),
                    () -> log.warn("Avatar thumbnail blurhash encode returned nothing for steamId={}", steamId));
        }
        if (StringUtils.isNotBlank(avatarFull)) {
            encoded += BlurhashJobSupport.encode(
                    () -> service.readAndEncode(avatarFull, BlurhashService.Type.FULL),
                    enc -> userRepository.updateAvatarFullBlurhash(steamId, enc.hash(), enc.dataUrl()),
                    () -> log.warn("Full avatar blurhash encode returned nothing for steamId={}", steamId));
        }

        log.info("Blurhash immediate finished for steamId={} encoded={} ", steamId, encoded);
        return encoded;
    }
}
