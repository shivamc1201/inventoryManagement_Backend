package com.nector.userservice.auth;

/** The login table an account lives in. Ids overlap between tables, so an id is meaningless without this. */
public enum AccountType {
    USER,
    SALESPERSON
}
