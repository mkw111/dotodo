package com.dotodo.workspace;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

@Service
public class WorkspaceService {
    public record Snapshot(Long revision,JsonNode data) {}
    private final WorkspaceRepository repository;
    private final ObjectMapper mapper;
    private final WorkspaceValidator validator;
    private final TransactionTemplate transaction;
    public WorkspaceService(WorkspaceRepository repository,ObjectMapper mapper,WorkspaceValidator validator,PlatformTransactionManager manager) {
        this.repository=repository;this.mapper=mapper;this.validator=validator;this.transaction=new TransactionTemplate(manager);
    }
    // Commit inside the lock: concurrent first loads cannot create duplicate documents.
    public synchronized Snapshot get(String accountId) { return transaction.execute(status -> snapshot(document(accountId))); }
    public synchronized Snapshot widget(String accountId, String day) {
        java.time.LocalDate date = widgetDay(day);
        Snapshot current = get(accountId);
        ObjectNode data = ((ObjectNode) current.data()).deepCopy();
        return WidgetWorkspace.prepareDaily(data, date) ? save(accountId, current.revision(), data) : current;
    }
    public synchronized Snapshot completeFromWidget(String accountId, String id, String day) {
        java.time.LocalDate date = widgetDay(day);
        Snapshot current = get(accountId);
        ObjectNode data = ((ObjectNode) current.data()).deepCopy();
        boolean prepared = WidgetWorkspace.prepareDaily(data, date);
        boolean completed = WidgetWorkspace.complete(data, id, date);
        return prepared || completed ? save(accountId, current.revision(), data) : current;
    }
    private java.time.LocalDate widgetDay(String day) {
        try {
            if (day == null || !day.matches("\\d{4}-\\d{2}-\\d{2}")) throw new IllegalArgumentException();
            return java.time.LocalDate.parse(day);
        } catch (RuntimeException error) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "날짜를 확인해 주세요.");
        }
    }
    public synchronized Snapshot save(String accountId, Long revision,JsonNode data) {
        validator.validate(data);
        return transaction.execute(status -> {
            WorkspaceDocument document=document(accountId);
            if(revision==null || !revision.equals(document.getRevision())) throw new ResponseStatusException(HttpStatus.CONFLICT,"다른 창에서 데이터가 변경됐어요. 새로 불러온 후 다시 시도해 주세요.");
            document.setContent(data.toString()); repository.saveAndFlush(document);
            return snapshot(document);
        });
    }
    private WorkspaceDocument document(String accountId) { return repository.findById(accountId).orElseGet(() -> repository.saveAndFlush(new WorkspaceDocument(accountId, initial().toString()))); }
    private Snapshot snapshot(WorkspaceDocument document) { try { return new Snapshot(document.getRevision(),mapper.readTree(document.getContent())); } catch(Exception e) { throw new IllegalStateException("Stored workspace is invalid",e); } }
    private JsonNode initial() {
        ObjectNode w=mapper.createObjectNode();w.put("schema",2);
        ArrayNode lists=w.putArray("lists"); String[] names={"업무","개인","건강","배움"};String[] ids={"work","personal","health","learn"};String[] colors={"#4776e6","#8a6ed7","#45a48a","#d99b43"};
        for(int i=0;i<ids.length;i++) lists.addObject().put("id",ids[i]).put("name",names[i]).put("color",colors[i]).put("icon","list");
        w.putArray("tasks");
        w.putArray("habits");w.putArray("sessions");w.putObject("timer").put("mode","focus").putNull("taskId").putNull("endAt").put("remaining",1500).put("duration",1500);
        w.putObject("settings").put("name","나").put("theme","light").put("accent","#4776e6").put("weekStart",0).put("focusMinutes",25).put("breakMinutes",5).put("showCompleted",true);
        return w;
    }
}
