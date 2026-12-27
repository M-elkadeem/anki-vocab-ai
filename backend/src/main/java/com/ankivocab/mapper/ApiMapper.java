package com.ankivocab.mapper;

import com.ankivocab.dto.CardResponse;
import com.ankivocab.dto.CollectionResponse;
import com.ankivocab.dto.DeckResponse;
import com.ankivocab.dto.StatusChangeResponse;
import com.ankivocab.dto.UserResponse;
import com.ankivocab.entity.Card;
import com.ankivocab.entity.CardStatusHistory;
import com.ankivocab.entity.Deck;
import com.ankivocab.entity.DeckCollection;
import com.ankivocab.entity.User;
import com.ankivocab.security.AudioLinks;
import com.ankivocab.service.CardEditService;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingConstants;
import org.mapstruct.Named;
import org.mapstruct.ReportingPolicy;

/** Turns entities into API responses. The build fails if a response field has no source. */
@Mapper(componentModel = MappingConstants.ComponentModel.SPRING, unmappedTargetPolicy = ReportingPolicy.ERROR,
        uses = AudioLinks.class)
public interface ApiMapper {

    UserResponse toResponse(User user);

    CollectionResponse toResponse(DeckCollection collection);

    @Mapping(target = "collectionId", source = "collection.id")
    DeckResponse toResponse(Deck deck);

    @Mapping(target = "deckId", source = "card.deck.id")
    @Mapping(target = "batchId", source = "card.batch.id")
    @Mapping(target = "wordAudioUrl", source = "card.wordAudio")
    @Mapping(target = "sentenceAudioUrl", source = "card.sentenceAudio")
    @Mapping(target = "aiChangesLeft", source = "card.aiChanges", qualifiedByName = "aiChangesLeft")
    CardResponse toResponse(Card card, boolean canUndo);

    StatusChangeResponse toResponse(CardStatusHistory change);

    /** Named, or MapStruct would use it for every number of the card. */
    @Named("aiChangesLeft")
    default int aiChangesLeft(int used) {
        return CardEditService.MAX_AI_CHANGES - used;
    }
}
