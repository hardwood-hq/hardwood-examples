/*
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Copyright The original authors
 *
 *  Licensed under the Apache Software License version 2.0, available at http://www.apache.org/licenses/LICENSE-2.0
 */
package dev.hardwood.examples.mapping;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/// The types the rows are mapped to. Each record component is matched to the column of the same
/// name, or of its snake_case form (`birthDate` reads `birth_date`).
final class Records {

    private Records() {
    }

    /// A row of `logical_types_test.parquet`: a selection of its logical types.
    record Person(int id, String name, LocalDate birthDate, Instant createdAtMillis,
                  LocalTime wakeTimeMillis, BigDecimal balance, UUID accountId) {
    }

    /// A row of `address_book_test.parquet`: a list of strings and a list of structs.
    record AddressBookEntry(String owner, List<String> ownerPhoneNumbers, List<Contact> contacts) {
    }

    record Contact(String name, String phoneNumber) {
    }

    /// A type that does not fit `logical_types_test.parquet`: its `name` column holds text, not a date.
    record Misfit(int id, LocalDate name) {
    }

    /// A row of `map_types_test.parquet`: two maps.
    record Settings(int id, Map<String, String> stringMap, Map<Integer, Long> intMap) {
    }
}
