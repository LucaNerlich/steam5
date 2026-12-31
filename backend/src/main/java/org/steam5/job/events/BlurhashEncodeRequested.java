package org.steam5.job.events;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.steam5.job.blurhash.BlurhashEnqueueListener;

/**
 * Application event to request Blurhash encoding for a specific appId or steamId.
 */
@Getter
@RequiredArgsConstructor
public class BlurhashEncodeRequested {

    private final Long appId;
    private final String steamId;
    private final BlurhashEnqueueListener.Type type;

}


