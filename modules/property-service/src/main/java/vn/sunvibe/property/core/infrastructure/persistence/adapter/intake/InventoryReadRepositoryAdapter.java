package vn.sunvibe.property.core.infrastructure.persistence.adapter.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.policy.intake.AddressNormalizer;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository;
import vn.sunvibe.shared.time.AppClock;

import java.sql.Date;
import java.sql.Timestamp;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Repository Implementation - scalar reads of properties and units (property-create intake spec 4.7, 4.10). Plain SQL, so an
 * odd legacy row cannot fail a read and no entity stays managed. Every value is a bound parameter.
 */
@Service
@RequiredArgsConstructor
public class InventoryReadRepositoryAdapter implements InventoryReadRepository {

    private static final String PROPERTY_COLUMNS = "select p.id, p.property_code, p.title, p.owner_id, p.asset_type, p.rental_layout,"
            + " p.ward_code, p.ward, p.street, p.address_norm, p.latitude, p.longitude, p.version, p.intake_id from properties p";
    private static final String UNIT_COLUMNS = "select u.id, u.property_id, u.unit_code, u.location_label, u.version,"
            + " u.availability_state from units u";
    /**
     * A user counts once however many rows name them, a landlord record once per row, which the third column keeps apart
     * (property-create paper-owner spec 4.3).
     */
    private static final String OWNER_COLUMNS = "user_id, party_id, case when party_id is null then null else id end as record_row";
    private static final String OWNER_ORDER = "user_id, party_id, record_row";
    /**
     * The homes of a landlord record, from its own ownership rows: the home names no user, and its OWNER rows of today are
     * this one alone (property-create paper-owner spec 4.3). Five values: the record, then the day four times.
     */
    private static final String OF_RECORD = " join property_ownerships o on o.property_id = p.id where o.party_id = ?"
            + " and o.relation_type = 'OWNER' and o.valid_from <= ? and (o.valid_to is null or o.valid_to >= ?)"
            + " and p.owner_id is null and not exists (select 1 from property_ownerships other where other.property_id = p.id"
            + " and other.id <> o.id and other.relation_type = 'OWNER' and other.valid_from <= ?"
            + " and (other.valid_to is null or other.valid_to >= ?))";
    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");

    private static final RowMapper<PropertyFacts> PROPERTY = (row, number) -> new PropertyFacts(row.getString("id"),
            row.getString("property_code"), row.getString("title"), row.getString("owner_id"), row.getString("asset_type"),
            row.getString("rental_layout"), row.getString("ward_code"), row.getString("ward"), row.getString("street"),
            row.getString("address_norm"), row.getObject("latitude", Double.class),
            row.getObject("longitude", Double.class), row.getLong("version"), row.getString("intake_id"));
    private static final RowMapper<UnitFacts> UNIT = (row, number) -> new UnitFacts(row.getString("id"),
            row.getString("property_id"), row.getString("unit_code"), row.getString("location_label"), row.getLong("version"),
            row.getString("availability_state"));

    private final JdbcTemplate jdbc;

    @Override
    public Optional<PropertyFacts> property(String propertyId) {
        return jdbc.query(PROPERTY_COLUMNS + " where p.id = ?", PROPERTY, propertyId).stream().findFirst();
    }

    @Override
    public List<UnitFacts> unitsOf(String propertyId) {
        return jdbc.query(UNIT_COLUMNS + " where u.property_id = ? order by u.unit_code, u.id", UNIT, propertyId);
    }

    @Override
    public Map<String, List<UnitFacts>> unitsOfEach(Collection<String> propertyIds) {
        if (propertyIds.isEmpty()) {
            return Map.of();
        }
        List<String> ids = List.copyOf(new LinkedHashSet<>(propertyIds));
        return jdbc.query(UNIT_COLUMNS + " where u.property_id in (" + marks(ids) + ") order by u.unit_code, u.id", UNIT,
                ids.toArray()).stream().collect(Collectors.groupingBy(UnitFacts::propertyId));
    }

    @Override
    public List<UnitFacts> units(Collection<String> unitIds) {
        if (unitIds.isEmpty()) {
            return List.of();
        }
        String marks = String.join(",", Collections.nCopies(unitIds.size(), "?"));
        return jdbc.query(UNIT_COLUMNS + " where u.id in (" + marks + ") order by u.unit_code, u.id", UNIT, unitIds.toArray());
    }

    /** Legacy rows are matched in Java: they stop growing at T-3, and section 9 counts them (property-create intake spec 4.10). */
    @Override
    public List<PropertyFacts> propertiesOfWard(String wardCode, String normalizedWardName) {
        List<PropertyFacts> ward = new ArrayList<>(jdbc.query(PROPERTY_COLUMNS + " where p.ward_code = ?", PROPERTY, wardCode));
        jdbc.query(PROPERTY_COLUMNS + " where p.ward_code is null", PROPERTY).stream()
                .filter(legacy -> Objects.equals(AddressNormalizer.normalize(legacy.wardName()), normalizedWardName))
                .forEach(ward::add);
        return ward;
    }

    @Override
    public Optional<PropertyFacts> ownedByCode(OwnerRef owner, String propertyCode) {
        List<Object> arguments = new ArrayList<>();
        String owned = ownedBy(owner, arguments);
        arguments.add(propertyCode);
        return jdbc.query(PROPERTY_COLUMNS + owned + " and p.property_code = ?", PROPERTY, arguments.toArray()).stream().findFirst();
    }

    @Override
    public List<PropertyFacts> ownedPage(OwnerRef owner, String wardCodeOrNull, String qOrNull, int offset, int limit) {
        List<Object> arguments = new ArrayList<>();
        String filter = ownedFilter(owner, wardCodeOrNull, qOrNull, arguments);
        arguments.add(limit);
        arguments.add(offset);
        return jdbc.query(PROPERTY_COLUMNS + filter + " order by p.id limit ? offset ?", PROPERTY, arguments.toArray());
    }

    @Override
    public long ownedCount(OwnerRef owner, String wardCodeOrNull, String qOrNull) {
        List<Object> arguments = new ArrayList<>();
        String filter = ownedFilter(owner, wardCodeOrNull, qOrNull, arguments);
        return jdbc.queryForObject("select count(*) from properties p" + filter, Long.class, arguments.toArray());
    }

    @Override
    public List<PropertyFacts> homesWithEndedProof(String partyId, int stops, int limit) {
        List<Object> arguments = new ArrayList<>();
        String owned = ownedBy(OwnerRef.party(partyId), arguments);
        arguments.add(stops);
        arguments.add(limit);
        return jdbc.query(PROPERTY_COLUMNS + owned + " and exists (select 1 from inventory_intakes i"
                + " join inventory_owner_proofs f on f.id = i.proof_id where i.result_property_id = p.id and i.status = 'COMPLETED'"
                + " and (f.withdrawn_at is not null or f.party_stops <> ?)) order by p.property_code limit ?", PROPERTY,
                arguments.toArray());
    }

    @Override
    public Optional<Instant> latestStopOnHomes(String partyId) {
        List<Object> arguments = new ArrayList<>();
        String owned = ownedBy(OwnerRef.party(partyId), arguments);
        return Optional.ofNullable(jdbc.queryForObject("select max(greatest(f.withdrawn_at, f.corrected_at)) from ("
                + "select distinct on (i.result_property_id, i.lead_id) i.proof_id from inventory_intakes i"
                + " where i.status = 'COMPLETED' and i.result_property_id in (select p.id from properties p" + owned + ")"
                + " order by i.result_property_id, i.lead_id, i.completed_at desc, i.id desc) n"
                + " join inventory_owner_proofs f on f.id = n.proof_id", Timestamp.class, arguments.toArray()))
                .map(Timestamp::toInstant);
    }

    /** The join and the start of the condition that leave the homes of this owner; its values go to the arguments. */
    private static String ownedBy(OwnerRef owner, List<Object> arguments) {
        arguments.add(owner.id());
        if (!owner.isParty()) {
            return " where p.owner_id = ?";
        }
        arguments.addAll(Collections.nCopies(4, Date.valueOf(today())));
        return OF_RECORD;
    }

    private static LocalDate today() {
        return LocalDate.ofInstant(AppClock.currentUTC(), VIETNAM);
    }

    private static String ownedFilter(OwnerRef owner, String wardCodeOrNull, String qOrNull, List<Object> arguments) {
        StringBuilder filter = new StringBuilder(ownedBy(owner, arguments));
        if (wardCodeOrNull != null) {
            // property-create intake spec 4.7: a legacy row has no ward code, so q alone can find it
            filter.append(qOrNull == null ? " and p.ward_code = ?" : " and (p.ward_code = ? or p.ward_code is null)");
            arguments.add(wardCodeOrNull);
        }
        if (qOrNull != null) {
            String pattern = "%" + escapeLike(qOrNull) + "%";
            // Punctuation alone normalizes to nothing, and an empty pattern would match every row
            String folded = AddressNormalizer.normalize(qOrNull);
            String normalized = folded.isBlank() ? pattern : "%" + escapeLike(folded) + "%";
            filter.append(" and (lower(p.street) like lower(?) escape '\\' or p.address_norm like ? escape '\\'"
                    + " or exists (select 1 from units u where u.property_id = p.id"
                    + " and lower(u.unit_code) like lower(?) escape '\\'))");
            arguments.add(pattern);
            arguments.add(normalized);
            arguments.add(pattern);
        }
        return filter.toString();
    }

    /** A-6: q is an escaped substring, so its wildcards match themselves. */
    private static String escapeLike(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    @Override
    public boolean ownsNow(String propertyId, OwnerRef owner) {
        if (owner.isParty()) {
            List<Object> arguments = new ArrayList<>();
            String owned = ownedBy(owner, arguments);
            arguments.add(propertyId);
            return jdbc.queryForObject("select count(*) from properties p" + owned + " and p.id = ?", Integer.class,
                    arguments.toArray()) > 0;
        }
        LocalDate today = today();
        return jdbc.queryForObject("select count(*) from property_ownerships where property_id = ? and user_id = ?"
                        + " and relation_type = 'OWNER' and valid_from <= ? and (valid_to is null or valid_to >= ?)",
                Integer.class, propertyId, owner.id(), Date.valueOf(today), Date.valueOf(today)) > 0;
    }

    @Override
    public List<OwnerRef> currentOwners(String propertyId, LocalDate today) {
        return jdbc.query("select distinct " + OWNER_COLUMNS + " from property_ownerships where property_id = ?"
                        + " and relation_type = 'OWNER' and valid_from <= ? and (valid_to is null or valid_to >= ?)"
                        + " order by " + OWNER_ORDER,
                (row, number) -> holder(row), propertyId, Date.valueOf(today), Date.valueOf(today));
    }

    @Override
    public List<HoldingFacts> holdingsOn(String propertyId, LocalDate today) {
        return jdbc.query("select user_id, party_id, relation_type, verification_state from property_ownerships where property_id = ?"
                        + " and valid_from <= ? and (valid_to is null or valid_to >= ?) order by user_id, party_id, relation_type",
                (row, number) -> new HoldingFacts(row.getString("user_id"), row.getString("relation_type"),
                        row.getString("verification_state"), row.getString("party_id")),
                propertyId, Date.valueOf(today), Date.valueOf(today));
    }

    @Override
    public List<PropertyFacts> properties(Collection<String> propertyIds) {
        if (propertyIds.isEmpty()) {
            return List.of();
        }
        List<String> ids = List.copyOf(new LinkedHashSet<>(propertyIds));
        return jdbc.query(PROPERTY_COLUMNS + " where p.id in (" + marks(ids) + ") order by p.id", PROPERTY, ids.toArray());
    }

    @Override
    public Map<String, List<OwnerRef>> currentOwnersOf(Collection<String> propertyIds, LocalDate today) {
        if (propertyIds.isEmpty()) {
            return Map.of();
        }
        List<String> ids = List.copyOf(new LinkedHashSet<>(propertyIds));
        Map<String, List<OwnerRef>> owners = new HashMap<>();
        jdbc.query("select distinct property_id, " + OWNER_COLUMNS + " from property_ownerships where property_id in ("
                        + marks(ids) + ") and relation_type = 'OWNER' and valid_from <= ? and (valid_to is null or valid_to >= ?)"
                        + " order by property_id, " + OWNER_ORDER,
                row -> {
                    owners.computeIfAbsent(row.getString("property_id"), id -> new ArrayList<>()).add(holder(row));
                }, withDay(ids, today));
        return owners;
    }

    @Override
    public Map<String, List<HoldingFacts>> holdingsOf(Collection<String> propertyIds, LocalDate today) {
        if (propertyIds.isEmpty()) {
            return Map.of();
        }
        List<String> ids = List.copyOf(new LinkedHashSet<>(propertyIds));
        Map<String, List<HoldingFacts>> holdings = new HashMap<>();
        jdbc.query("select property_id, user_id, party_id, relation_type, verification_state from property_ownerships"
                        + " where property_id in (" + marks(ids) + ") and valid_from <= ? and (valid_to is null or valid_to >= ?)"
                        + " order by property_id, user_id, party_id, relation_type",
                row -> {
                    holdings.computeIfAbsent(row.getString("property_id"), id -> new ArrayList<>())
                            .add(new HoldingFacts(row.getString("user_id"), row.getString("relation_type"),
                                    row.getString("verification_state"), row.getString("party_id")));
                }, withDay(ids, today));
        return holdings;
    }

    /** Whom an ownership row names: the account, or the landlord record (exactly one of the two is stored). */
    private static OwnerRef holder(ResultSet row) throws SQLException {
        String userId = row.getString("user_id");
        return userId != null ? OwnerRef.user(userId) : OwnerRef.party(row.getString("party_id"));
    }

    private static String marks(List<String> ids) {
        return String.join(",", Collections.nCopies(ids.size(), "?"));
    }

    /** The ids, then the day twice, in the order of a statement that ends with the validity of a row on that day. */
    private static Object[] withDay(List<String> ids, LocalDate today) {
        List<Object> arguments = new ArrayList<>(ids);
        arguments.add(Date.valueOf(today));
        arguments.add(Date.valueOf(today));
        return arguments.toArray();
    }

    /**
     * listing-publish E06-S2 spec E06S2-D12: the ward and province come from the catalog only, through the property's
     * ward code; a legacy free-text ward is never read.
     */
    @Override
    public List<UnitProfileRow> unitProfiles(Collection<String> unitIds) {
        if (unitIds.isEmpty()) {
            return List.of();
        }
        List<String> ids = List.copyOf(new LinkedHashSet<>(unitIds));
        return jdbc.query("select u.id, p.asset_type, pr.code as province_code, pr.name as province_name,"
                        + " w.code as ward_code, w.name as ward_name, u.bedrooms, u.bathrooms, u.area_sqm from units u"
                        + " join properties p on p.id = u.property_id left join wards w on w.code = p.ward_code"
                        + " left join provinces pr on pr.code = w.province_code where u.id in (" + marks(ids) + ")"
                        + " order by u.id",
                (row, number) -> new UnitProfileRow(row.getString("id"), row.getString("asset_type"),
                        row.getString("province_code"), row.getString("province_name"), row.getString("ward_code"),
                        row.getString("ward_name"), row.getInt("bedrooms"), row.getInt("bathrooms"),
                        row.getDouble("area_sqm")),
                ids.toArray());
    }

    @Override
    public long nextIntakeCodeNumber() {
        return jdbc.queryForObject("select nextval('property_intake_code_seq')", Long.class);
    }
}
