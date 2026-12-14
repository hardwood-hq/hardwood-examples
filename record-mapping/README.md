# Record Mapping

Map Parquet rows onto **Java records**, three ways, and compare them on the same files:

1. **Schema known at compile time** — [`StaticMapper`](src/main/java/dev/hardwood/examples/mapping/StaticMapper.java)
   reads each field with the typed accessor of its type.
2. **Record type known at runtime, typed accessors** — [`PlanMapper`](src/main/java/dev/hardwood/examples/mapping/PlanMapper.java)
   looks at the record class and the file schema once, chooses one typed accessor per record
   component, and then only calls them.
3. **Record type known at runtime, generic accessor** — [`GenericMapper`](src/main/java/dev/hardwood/examples/mapping/GenericMapper.java)
   reads every field with `getValue` and converts each value to its component's type.

The example maps three tiny bundled files (no download) with all three mappers and checks that they
produce equal records. The how-to [Map Rows to Your Own Types](https://hardwood.dev/latest/how-to/map-rows/)
describes the three approaches; this example has the complete code.

## What you'll learn

- Write a mapper for a schema you know: typed accessors by name, `null` for an absent list or an
  optional leaf, `isValueNull()` before a primitive map value.
- Build a mapper for a record type known only at runtime: match each component to a column, choose
  its typed accessor from the column's shape (`isStruct()`, `isList()`, `isMap()`) and annotation,
  and refuse a component the column cannot hold before reading a row.
- Map with `getValue`, which returns each value decoded to the Java type of its annotation, boxed,
  and nested values as `PqStruct`, `PqList` and `PqMap`.
- When to use which: the typed mappers decide once per field, the generic one per row and value.

## The data

Three tiny fixtures from Hardwood's test suite, bundled under [`src/main/resources`](src/main/resources):

| File | Rows | Mapped to |
|---|--:|---|
| [`logical_types_test.parquet`](https://github.com/hardwood-hq/hardwood/blob/v1.0.0.CR2/core/src/test/resources/logical_types_test.parquet) — one column per logical type | 3 | `Person(int id, String name, LocalDate birthDate, Instant createdAtMillis, LocalTime wakeTimeMillis, BigDecimal balance, UUID accountId)` |
| [`address_book_test.parquet`](https://github.com/hardwood-hq/hardwood/blob/v1.0.0.CR2/core/src/test/resources/address_book_test.parquet) — a `list<string>` and a `list<struct<name, phoneNumber>>` | 2 | `AddressBookEntry(String owner, List<String> ownerPhoneNumbers, List<Contact> contacts)` |
| [`map_types_test.parquet`](https://github.com/hardwood-hq/hardwood/blob/v1.0.0.CR2/core/src/test/resources/map_types_test.parquet) — `map<string,string>` and `map<int32,int64>` | 3 | `Settings(int id, Map<String, String> stringMap, Map<Integer, Long> intMap)` |

A record component reads the column of the same name, or of its snake_case form: `birthDate` reads
`birth_date`. A record maps only the columns it names; `Person` leaves most of its file's columns
out.

## Run it

No setup beyond a JDK 21+. Pick either Maven or Docker.

**Maven** (from this folder, using the bundled Maven wrapper):

```shell
cd record-mapping
./mvnw -q compile exec:java
```

**Docker:**

```shell
cd record-mapping
docker compose run --rm --build record-mapping
```

## Expected output

```
=== Persons ===
  Person[id=1, name=Alice, birthDate=1990-01-15, createdAtMillis=2025-01-01T10:30:00Z, wakeTimeMillis=07:30, balance=1234.56, accountId=12345678-1234-5678-1234-567812345678]
  Person[id=2, name=Bob, birthDate=1985-06-30, createdAtMillis=2025-01-02T14:45:30Z, wakeTimeMillis=08:00, balance=9876.54, accountId=87654321-4321-8765-4321-876543218765]
  Person[id=3, name=Charlie, birthDate=2000-12-25, createdAtMillis=2025-01-03T09:15:45Z, wakeTimeMillis=06:45, balance=5555.55, accountId=aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee]
  All three mappers agree on 3 rows.

=== Address book ===
  AddressBookEntry[owner=Julien Le Dem, ownerPhoneNumbers=[555 123 4567, 555 666 1337], contacts=[Contact[name=Dmitriy Ryaboy, phoneNumber=555 987 6543], Contact[name=Chris Aniszczyk, phoneNumber=null]]]
  AddressBookEntry[owner=A. Nonymous, ownerPhoneNumbers=[], contacts=[]]
  All three mappers agree on 2 rows.

=== Settings ===
  Settings[id=1, stringMap={greeting=hello, farewell=goodbye}, intMap={1=100, 2=200, 3=300}]
  Settings[id=2, stringMap={color=blue}, intMap={10=1000}]
  Settings[id=3, stringMap={}, intMap={}]
  All three mappers agree on 3 rows.

=== A type that does not fit ===
  Component 'Misfit.name' (LocalDate) reads column 'name' (BYTE_ARRAY annotated STRING), which LocalDate cannot hold
```

The last section maps `logical_types_test.parquet` onto `Misfit(int id, LocalDate name)`, whose
`name` column holds text: `PlanMapper` refuses it when it is built, before reading a row.

## How it works

[`Main.java`](src/main/java/dev/hardwood/examples/mapping/Main.java) opens each file, builds a
`PlanMapper` from its schema, and maps every row with the three mappers.
[`Records.java`](src/main/java/dev/hardwood/examples/mapping/Records.java) holds the target types,
[`Fields.java`](src/main/java/dev/hardwood/examples/mapping/Fields.java) the name matching both
runtime mappers share, and
[`Datasets.java`](src/main/java/dev/hardwood/examples/mapping/Datasets.java) reads the fixtures from
the classpath.

- **Decide once, call per row.** `PlanMapper.of` walks the record's components and the schema
  together and keeps one reader per component: a struct becomes a nested `PlanMapper` over
  `getStruct`, a list one of its typed views (`strings()`, `structs()`), a map a key and a value
  reader over `PqMap.Entry`'s typed getters, a leaf the typed accessor of the component's type.
  Mapping a row calls those readers and the record's canonical constructor, nothing else.
- **Check before reading.** Each reader is chosen only after checking that the column holds values
  of the component's type, without loss: a `LocalDate` needs a `DATE` column, an `int` an `INT32`
  that is not an unsigned `INT(32)`, a primitive `int` a required column, a `List` a list or a
  repeated column. The same check covers list elements, map keys and map values. A mismatch is an
  `IllegalArgumentException` naming the component and the column, raised when the mapper is built.
- **The generic mapper decides per row.** `GenericMapper` takes the value `getValue` returns and
  converts it by its class: a `PqStruct` into a record, a `PqList` into a `List`, a `Byte` from an
  `INT(8)` column into an `int`. It needs no plan and no table of types, but repeats for every row
  what `PlanMapper` decides once: the field lookup by name, the record's constructor, each value's
  class. Both runtime mappers box primitive values on their way to the record's constructor.
- **Values are copies.** Every mapper copies lists and maps into its own `ArrayList` and
  `LinkedHashMap`, so a mapped record holds no `PqStruct`, `PqList` or `PqMap`, and with them none
  of the batch the row was read from.

`PlanMapper` reads the component types this example's records use. Another type is one more entry
in its table of typed accessors (`LEAVES`, or `KEYS` and `VALUES` for maps) and one more case in its
`holds` check.

## Learn more

- How-to: [Map Rows to Your Own Types](https://hardwood.dev/latest/how-to/map-rows/), which
  describes the three approaches, and [Read Row by Row](https://hardwood.dev/latest/how-to/row-reader/)
- Reference: [Typed Accessors](https://hardwood.dev/latest/reference/accessors/), including the
  [generic accessors](https://hardwood.dev/latest/reference/accessors/#generic-accessors) and
  [value lifetime](https://hardwood.dev/latest/reference/accessors/#value-lifetime)
- API reference (Javadoc): <https://hardwood.dev/api/1.0.0.Final/>
