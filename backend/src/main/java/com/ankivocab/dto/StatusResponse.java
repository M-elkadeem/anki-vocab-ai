package com.ankivocab.dto;

import com.ankivocab.client.CircuitState;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "OK: calls go through. PAUSED: too many failures, so the service is left alone for a while. "
        + "TESTING: the next two calls decide whether it works again.")
public record StatusResponse(CircuitState aiText, CircuitState aiAudio, CircuitState anki) {
}
