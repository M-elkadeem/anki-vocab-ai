package com.ankivocab.security;

import com.ankivocab.entity.AudioClip;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/**
 * Creates and checks links to a sound. An audio player cannot send the login token, so the link carries its
 * own proof: a signed token for this one sound. It is not a login, because it names another issuer.
 */
@Component
public class AudioLinks {

    static final String ISSUER = "anki-vocab-audio";

    private final JwtEncoder encoder;
    private final NimbusJwtDecoder decoder;
    private final JwtProperties properties;

    public AudioLinks(JwtEncoder encoder, JwtProperties properties) {
        this.encoder = encoder;
        this.properties = properties;
        this.decoder = NimbusJwtDecoder.withSecretKey(properties.key()).macAlgorithm(MacAlgorithm.HS256).build();
        this.decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(ISSUER));
    }

    public String toUrl(AudioClip clip) {
        if (clip == null) {
            return null;
        }
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(ISSUER)
                .subject(clip.getId().toString())
                .expiresAt(now.plus(properties.audioLinkLifetime()))
                .build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        String token = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return ServletUriComponentsBuilder.fromCurrentContextPath().path("/api/audio/" + token).toUriString();
    }

    /** Returns the id of the sound that the link was made for. */
    public Long readClipId(String token) {
        try {
            return Long.valueOf(decoder.decode(token).getSubject());
        } catch (JwtException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "This audio link is wrong or has expired. Load the card again to get a new one");
        }
    }
}
