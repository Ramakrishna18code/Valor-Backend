package com.valor.assets;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.valor.assets.DataTransferDtos.*;

@Service
class DataTransferService {
    private final EntityManager em;
    private final ObjectMapper mapper;

    DataTransferService(EntityManager em, ObjectMapper mapper) { this.em = em; this.mapper = mapper; }

    @Transactional(readOnly = true)
    ExportDocument export(Set<String> requested) {
        Set<String> types = requested == null || requested.isEmpty()
                ? Set.of("buildings", "lifts", "amcContracts") : normalize(requested);
        Map<String, List<JsonNode>> result = new LinkedHashMap<>();
        for (String type : types) result.put(type, exportType(type));
        return new ExportDocument(FORMAT, VERSION, Instant.now(), result);
    }

    Preview preview(JsonNode document) {
        List<ValidationIssue> errors = new ArrayList<>();
        List<ValidationIssue> warnings = new ArrayList<>();
        Map<String, Integer> counts = new LinkedHashMap<>();
        if (document == null || !document.isObject()) {
            errors.add(new ValidationIssue("document", "", "", "A JSON object is required."));
            return new Preview(FORMAT, VERSION, null, counts, errors, warnings, false);
        }
        String format = text(document, "format");
        int version = document.path("schemaVersion").asInt(-1);
        if (!FORMAT.equals(format)) errors.add(new ValidationIssue("document", "", "format", "Unsupported export format."));
        if (version != VERSION) errors.add(new ValidationIssue("document", "", "schemaVersion", "Unsupported schema version."));
        JsonNode entities = document.get("entities");
        if (entities == null || !entities.isObject()) errors.add(new ValidationIssue("document", "", "entities", "Entities object is required."));
        else entities.fields().forEachRemaining(entry -> {
            String type = entry.getKey(); JsonNode rows = entry.getValue();
            if (!Set.of("buildings", "lifts", "amcContracts", "assets", "customers", "technicians").contains(type)) {
                errors.add(new ValidationIssue(type, "", "", "Unsupported entity type.")); return;
            }
            if (!rows.isArray()) { errors.add(new ValidationIssue(type, "", "", "Entity collection must be an array.")); return; }
            counts.put(type, rows.size());
            Set<String> refs = new HashSet<>(); int index = 0;
            for (JsonNode row : rows) {
                String ref = row.path("ref").asText("row-" + index);
                if (!refs.add(ref)) errors.add(new ValidationIssue(type, ref, "ref", "Duplicate file-local reference."));
                if (!row.isObject()) errors.add(new ValidationIssue(type, ref, "", "Record must be an object."));
                if (Set.of("customers", "technicians", "assets").contains(type))
                    warnings.add(new ValidationIssue(type, ref, "", "This entity is export-supported but import is intentionally restricted."));
                index++;
            }
        });
        return new Preview(format, version, parseInstant(document.path("exportedAt").asText(null)), counts, errors, warnings,
                errors.isEmpty() && warnings.stream().noneMatch(w -> Set.of("customers", "technicians", "assets").contains(w.entity())));
    }

    @Transactional
    ImportResult importCreateOnly(JsonNode document) {
        Preview preview = preview(document);
        if (!preview.importable()) throw new IllegalArgumentException("Import contains validation errors or restricted entity types.");
        JsonNode entities = document.get("entities");
        Map<String, Integer> counts = new LinkedHashMap<>(); Map<String, Long> idMap = new LinkedHashMap<>();
        Map<String, Building> buildings = new HashMap<>(); Map<String, Lift> lifts = new HashMap<>();
        JsonNode buildingRows = entities.get("buildings");
        if (buildingRows != null) for (JsonNode row : buildingRows) {
            String ref = required(row, "ref", "building"); Long customerId = requiredLong(row, "customerProfileId", "building", ref);
            if (em.find(com.valor.auth.CustomerProfile.class, customerId) == null) throw issue("building", ref, "customerProfileId", "Customer profile was not found.");
            Building b = new Building(); b.setCustomer(em.find(com.valor.auth.CustomerProfile.class, customerId));
            b.setBuildingName(requiredText(row,"buildingName","building",ref)); b.setBuildingType(text(row,"buildingType")); b.setAddress(text(row,"address")); b.setCity(text(row,"city")); b.setState(text(row,"state")); b.setPincode(text(row,"pincode"));
            b.setLatitude(row.path("latitude").decimalValue()); b.setLongitude(row.path("longitude").decimalValue()); b.setStatus(text(row,"status") == null ? "ACTIVE" : text(row,"status")); b.setActive(row.path("active").asBoolean(true)); em.persist(b); buildings.put(ref,b); idMap.put(ref,b.getId()); counts.merge("buildings",1,Integer::sum);
        }
        JsonNode liftRows = entities.get("lifts");
        if (liftRows != null) for (JsonNode row : liftRows) {
            String ref=required(row,"ref","lift"); String buildingRef=requiredText(row,"buildingRef","lift",ref); Building b=buildings.get(buildingRef); if(b==null){Long id=referenceId(buildingRef,"building");b=em.find(Building.class,id);} if(b==null)throw issue("lift",ref,"buildingRef","Building reference was not found.");
            Lift l=new Lift();l.setBuilding(b);l.setName(requiredText(row,"name","lift",ref));l.setLiftNumber(text(row,"liftNumber"));l.setSerialNumber(text(row,"serialNumber"));l.setManufacturer(text(row,"manufacturer"));l.setModel(text(row,"model"));String status=text(row,"currentStatus");if(status!=null)l.setCurrentStatus(LiftStatus.valueOf(status));String date=text(row,"nextMaintenanceDate");if(date!=null&&!date.equals("null"))l.setNextMaintenanceDate(LocalDate.parse(date));l.setActive(row.path("active").asBoolean(true));em.persist(l);lifts.put(ref,l);idMap.put(ref,l.getId());counts.merge("lifts",1,Integer::sum);
        }
        JsonNode amcRows=entities.get("amcContracts"); if(amcRows!=null)for(JsonNode row:amcRows){String ref=required(row,"ref","amcContract");String liftRef=requiredText(row,"liftRef","amcContract",ref);Lift l=lifts.get(liftRef);if(l==null){Long id=referenceId(liftRef,"lift");l=em.find(Lift.class,id);}if(l==null)throw issue("amcContract",ref,"liftRef","Lift reference was not found.");AmcContract a=new AmcContract();a.setLift(l);a.setAmcNumber(requiredText(row,"amcNumber","amcContract",ref));a.setPlan(requiredText(row,"plan","amcContract",ref));a.setCoverageDetails(text(row,"coverageDetails"));a.setStartDate(LocalDate.parse(requiredText(row,"startDate","amcContract",ref)));a.setEndDate(LocalDate.parse(requiredText(row,"endDate","amcContract",ref)));String renewal=text(row,"renewalDate");if(renewal!=null&&!renewal.equals("null"))a.setRenewalDate(LocalDate.parse(renewal));if(a.getEndDate().isBefore(a.getStartDate()))throw issue("amcContract",ref,"endDate","End date precedes start date.");em.persist(a);idMap.put(ref,a.getId());counts.merge("amcContracts",1,Integer::sum);}
        em.flush(); buildings.forEach((ref, entity) -> idMap.put(ref, entity.getId())); lifts.forEach((ref, entity) -> idMap.put(ref, entity.getId())); return new ImportResult(counts,idMap);
    }

    private List<JsonNode> exportType(String type) {
        List<JsonNode> rows = new ArrayList<>();
        switch (type) {
            case "buildings" -> em.createQuery("select b from Building b join fetch b.customer order by b.id", Building.class).getResultList().forEach(b -> rows.add(building(b)));
            case "lifts" -> em.createQuery("select l from Lift l join fetch l.building b join fetch b.customer order by l.id", Lift.class).getResultList().forEach(l -> rows.add(lift(l)));
            case "amcContracts" -> em.createQuery("select a from AmcContract a join fetch a.lift l join fetch l.building b join fetch b.customer order by a.id", AmcContract.class).getResultList().forEach(a -> rows.add(amc(a)));
            case "customers" -> em.createQuery("select c from CustomerProfile c join fetch c.user order by c.id", com.valor.auth.CustomerProfile.class).getResultList().forEach(c -> rows.add(customer(c)));
            case "technicians" -> em.createQuery("select t from TechnicianProfile t join fetch t.user order by t.id", com.valor.auth.TechnicianProfile.class).getResultList().forEach(t -> rows.add(technician(t)));
            case "assets" -> { }
            default -> throw new IllegalArgumentException("Unsupported entity type");
        }
        return rows;
    }
    private ObjectNode base(String type, Long id) { ObjectNode n=mapper.createObjectNode(); n.put("ref", type+"-"+id); n.put("sourceId", id); return n; }
    private JsonNode building(Building b){ObjectNode n=base("building",b.getId());n.put("customerProfileId",b.getCustomer().getId());n.put("buildingName",b.getBuildingName());n.put("buildingType",b.getBuildingType());n.put("address",b.getAddress());n.put("city",b.getCity());n.put("state",b.getState());n.put("pincode",b.getPincode());n.put("latitude",b.getLatitude());n.put("longitude",b.getLongitude());n.put("status",b.getStatus());n.put("active",b.isActive());n.put("createdAt",String.valueOf(b.getCreatedAt()));n.put("updatedAt",String.valueOf(b.getUpdatedAt()));return n;}
    private JsonNode lift(Lift l){ObjectNode n=base("lift",l.getId());n.put("buildingRef","building-"+l.getBuilding().getId());n.put("name",l.getName());n.put("liftNumber",l.getLiftNumber());n.put("serialNumber",l.getSerialNumber());n.put("manufacturer",l.getManufacturer());n.put("model",l.getModel());n.put("currentStatus",String.valueOf(l.getCurrentStatus()));n.put("nextMaintenanceDate",String.valueOf(l.getNextMaintenanceDate()));n.put("active",l.isActive());return n;}
    private JsonNode amc(AmcContract a){ObjectNode n=base("amcContract",a.getId());n.put("liftRef","lift-"+a.getLift().getId());n.put("amcNumber",a.getAmcNumber());n.put("plan",a.getPlan());n.put("coverageDetails",a.getCoverageDetails());n.put("startDate",String.valueOf(a.getStartDate()));n.put("endDate",String.valueOf(a.getEndDate()));n.put("status",String.valueOf(a.getStatus()));n.put("renewalDate",String.valueOf(a.getRenewalDate()));return n;}
    private JsonNode customer(com.valor.auth.CustomerProfile c){ObjectNode n=base("customer",c.getId());n.put("profileId",c.getId());n.put("fullName",c.getFullName());n.put("email",c.getUser().getEmail());n.put("phone",c.getUser().getPhone());n.put("address",c.getAddress());n.put("status",c.getStatus());return n;}
    private JsonNode technician(com.valor.auth.TechnicianProfile t){ObjectNode n=base("technician",t.getId());n.put("profileId",t.getId());n.put("employeeId",t.getEmployeeId());n.put("assignedArea",t.getAssignedArea());n.put("specialization",t.getSpecialization());n.put("availabilityStatus",t.getAvailabilityStatus());return n;}
    private Set<String> normalize(Set<String> input){Set<String> out=new LinkedHashSet<>();for(String s:input){String v=s.trim();if(!Set.of("buildings","lifts","amcContracts","assets","customers","technicians").contains(v))throw new IllegalArgumentException("Unsupported entity type: "+v);out.add(v);}return out;}
    private String text(JsonNode n,String field){return n.path(field).isTextual()?n.path(field).asText():null;}
    private Instant parseInstant(String value){try{return value==null?null:Instant.parse(value);}catch(Exception e){return null;}}
    private String required(JsonNode row,String field,String entity){return requiredText(row,field,entity,row.path("ref").asText("row"));}
    private String requiredText(JsonNode row,String field,String entity,String ref){String value=text(row,field);if(value==null||value.isBlank())throw issue(entity,ref,field,"Required field is missing.");return value;}
    private Long requiredLong(JsonNode row,String field,String entity,String ref){if(!row.path(field).canConvertToLong()||row.path(field).asLong()<1)throw issue(entity,ref,field,"A positive numeric reference is required.");return row.path(field).asLong();}
    private Long referenceId(String ref,String prefix){if(ref==null||!ref.startsWith(prefix+"-"))return null;try{return Long.valueOf(ref.substring(prefix.length()+1));}catch(NumberFormatException e){return null;}}
    private IllegalArgumentException issue(String entity,String ref,String field,String message){return new IllegalArgumentException(entity+" "+ref+" "+field+": "+message);}
}
