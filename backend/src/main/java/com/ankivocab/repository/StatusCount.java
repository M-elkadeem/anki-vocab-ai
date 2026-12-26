package com.ankivocab.repository;

import com.ankivocab.entity.CardStatus;

/** How many cards have a given status. */
public record StatusCount(CardStatus status, long count) {
}
