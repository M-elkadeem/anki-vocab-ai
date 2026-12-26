package com.ankivocab.service;

import com.ankivocab.entity.User;

/** Who is making the request. Everything a service reads or writes belongs to this user. */
public interface CurrentUser {

    User get();
}
