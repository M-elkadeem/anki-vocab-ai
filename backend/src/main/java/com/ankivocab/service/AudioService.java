package com.ankivocab.service;

import com.ankivocab.entity.AudioClip;
import com.ankivocab.exception.NotFoundException;
import com.ankivocab.repository.AudioClipRepository;
import com.ankivocab.security.AudioLinks;
import org.springframework.stereotype.Service;

@Service
public class AudioService {

    private final AudioClipRepository clips;
    private final AudioLinks links;

    public AudioService(AudioClipRepository clips, AudioLinks links) {
        this.clips = clips;
        this.links = links;
    }

    public byte[] mp3(String linkToken) {
        Long id = links.readClipId(linkToken);
        return clips.findById(id).map(AudioClip::getMp3).orElseThrow(() -> new NotFoundException("Sound", id));
    }
}
