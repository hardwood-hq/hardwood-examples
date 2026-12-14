/*
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Copyright The original authors
 *
 *  Licensed under the Apache Software License version 2.0, available at http://www.apache.org/licenses/LICENSE-2.0
 */
package dev.hardwood.examples.mapping;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.hardwood.examples.mapping.Records.AddressBookEntry;
import dev.hardwood.examples.mapping.Records.Contact;
import dev.hardwood.examples.mapping.Records.Person;
import dev.hardwood.examples.mapping.Records.Settings;
import dev.hardwood.row.PqList;
import dev.hardwood.row.PqMap;
import dev.hardwood.row.PqStruct;
import dev.hardwood.row.StructAccessor;

/// Maps rows whose schema is known when the code is written: one typed accessor per field, by name.
final class StaticMapper {

    private StaticMapper() {
    }

    static Person person(StructAccessor row) {
        return new Person(
                row.getInt("id"),
                row.getString("name"),
                row.getDate("birth_date"),
                row.getTimestamp("created_at_millis"),
                row.getTime("wake_time_millis"),
                row.getDecimal("balance"),
                row.getUuid("account_id"));
    }

    static AddressBookEntry addressBookEntry(StructAccessor row) {
        // An absent list reads as null, an empty one as a list of size 0.
        PqList phones = row.getList("ownerPhoneNumbers");
        PqList contacts = row.getList("contacts");
        return new AddressBookEntry(
                row.getString("owner"),
                phones == null ? null : new ArrayList<>(phones.strings()),
                contacts == null ? null : contacts(contacts));
    }

    private static List<Contact> contacts(PqList list) {
        List<Contact> contacts = new ArrayList<>();
        for (PqStruct contact : list.structs()) {
            contacts.add(contact == null ? null : new Contact(contact.getString("name"), contact.getString("phoneNumber")));
        }
        return contacts;
    }

    static Settings settings(StructAccessor row) {
        return new Settings(row.getInt("id"), stringMap(row.getMap("string_map")), intMap(row.getMap("int_map")));
    }

    private static Map<String, String> stringMap(PqMap map) {
        if (map == null) {
            return null;
        }
        Map<String, String> values = new LinkedHashMap<>();
        for (PqMap.Entry entry : map.getEntries()) {
            values.put(entry.getStringKey(), entry.getStringValue());
        }
        return values;
    }

    private static Map<Integer, Long> intMap(PqMap map) {
        if (map == null) {
            return null;
        }
        Map<Integer, Long> values = new LinkedHashMap<>();
        for (PqMap.Entry entry : map.getEntries()) {
            // getLongValue returns a primitive, so a null value is tested first
            values.put(entry.getIntKey(), entry.isValueNull() ? null : entry.getLongValue());
        }
        return values;
    }
}
