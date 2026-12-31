package org.steam5.job;

import org.apache.commons.lang3.StringUtils;
import org.steam5.service.BlurhashService;

import java.util.function.Consumer;
import java.util.function.Supplier;

final class BlurhashJobSupport {

    private BlurhashJobSupport() {
    }

    static int encode(Supplier<BlurhashService.Encoded> encoder, Consumer<BlurhashService.Encoded> onEncoded,
                      Runnable onFailure) {
        final BlurhashService.Encoded encoded = encoder.get();
        if (encoded == null) {
            onFailure.run();
            return 0;
        }
        onEncoded.accept(encoded);
        return 1;
    }

    static boolean needsEncode(String existingHash, String url) {
        return StringUtils.isBlank(existingHash) && StringUtils.isNotBlank(url);
    }
}
