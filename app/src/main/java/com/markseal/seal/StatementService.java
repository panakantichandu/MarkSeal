package com.markseal.seal;

import com.markseal.common.NotFoundException;
import com.markseal.common.UserInputException;
import java.util.UUID;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
public class StatementService {

    private final BatchRepository batches;
    private final JsonMapper jsonMapper;

    public StatementService(BatchRepository batches, JsonMapper jsonMapper) {
        this.batches = batches;
        this.jsonMapper = jsonMapper;
    }

    public Statement statement(UUID batchId) {
        Batch batch = batches.find(batchId).orElseThrow(() -> new NotFoundException("batch"));
        if (!batch.sealed()) {
            throw new UserInputException("Only a sealed version has a statement.");
        }
        return Statement.of(batch);
    }

    /** Pretty-printed JSON with a final newline, ready to commit as statements/{batchId}.json. */
    public String statementJson(UUID batchId) {
        return jsonMapper.writerWithDefaultPrettyPrinter().writeValueAsString(statement(batchId)) + "\n";
    }
}
