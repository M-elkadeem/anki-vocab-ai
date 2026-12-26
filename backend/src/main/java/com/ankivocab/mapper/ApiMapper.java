package com.ankivocab.mapper;

import com.ankivocab.dto.CardResponse;
import com.ankivocab.dto.CollectionResponse;
import com.ankivocab.dto.DeckResponse;
import com.ankivocab.dto.UserResponse;
import com.ankivocab.entity.Card;
import com.ankivocab.entity.Deck;
import com.ankivocab.entity.DeckCollection;
import com.ankivocab.entity.User;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingConstants;
import org.mapstruct.ReportingPolicy;

/** Turns entities into API responses. The build fails if a response field has no source. */
@Mapper(componentModel = MappingConstants.ComponentModel.SPRING, unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface ApiMapper {

    UserResponse toResponse(User user);

    CollectionResponse toResponse(DeckCollection collection);

    @Mapping(target = "collectionId", source = "collection.id")
    DeckResponse toResponse(Deck deck);

    @Mapping(target = "deckId", source = "deck.id")
    @Mapping(target = "batchId", source = "batch.id")
    CardResponse toResponse(Card card);
}
