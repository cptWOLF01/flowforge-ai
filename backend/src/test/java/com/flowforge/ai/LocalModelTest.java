package com.flowforge.ai;

import static com.flowforge.common.Data.json;
import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class LocalModelTest {

  static final String START = """
  {"name":"Sensor","sample":{"temp":65},"steps":[{"type":"MANUAL_TRIGGER","config":{}},
  """;
  static final String BRANCH =
    START +
    """
    {"type":"IF","config":{"left":"{{trigger.temp}}","operator":"gte","right":65}},
    {"from":1,"route":"true","type":"LOG","config":{}},
    {"from":1,"route":"false","type":"TEXT_FORMATTER","config":{"text":"Low"}}]}
    """;

  @Test
  void bindsOmittedListsToTheirParent() {
    var plan = json(
      """
      {"name":"Unique","sample":{"text":"a,b,a"},"steps":[
      {"type":"MANUAL_TRIGGER","config":{}},
      {"type":"TEXT_SPLIT","config":{"text":"{{trigger.text}}","separator":","}},
      {"type":"REMOVE_DUPLICATES","config":{}},
      {"type":"COUNT_ITEMS","config":{}}]}
      """
    );
    var result = LocalModel.compile(
      plan,
      "Split text on commas and count unique items"
    );
    assertEquals(
      "{{input.items}}",
      result.graph().at("/nodes/2/config/items").asText()
    );
    DraftCheck.verify(result.graph(), result.sample());
  }

  @Test
  void preservesExplicitSeparator() {
    var plan = json(
      START +
        "{\"type\":\"TEXT_SPLIT\",\"config\":{\"text\":\"{{trigger.temp}}\",\"separator\":\".\"}}]}"
    );
    assertEquals(
      ",",
      LocalModel.compile(plan, "Split trigger.temp at each comma")
        .graph()
        .at("/nodes/1/config/separator")
        .asText()
    );
    assertFalse(Patterns.routingHint("manual API then Slack").isBlank());
  }

  @Test
  void preservesBoundaryAndBranches() {
    var graph = LocalModel.compile(
      json(BRANCH),
      "if temp is above 65 then log otherwise output Low"
    ).graph();
    assertEquals("gt", graph.at("/nodes/1/config/operator").asText());
    assertEquals("false", graph.at("/edges/2/sourceHandle").asText());
    assertEquals("step1", graph.at("/edges/2/source").asText());
    assertEquals(
      "lte",
      LocalModel.compile(json(BRANCH), "temp at most 65")
        .graph()
        .at("/nodes/1/config/operator")
        .asText()
    );
    assertEquals(
      "gte",
      LocalModel.compile(json(BRANCH), "temp at least 65")
        .graph()
        .at("/nodes/1/config/operator")
        .asText()
    );
  }

  @Test
  void rejectsInvalidOutputAndInventedDestinations() {
    for (String step : new String[] {
      "{\"type\":\"LOG\",\"from\":8,\"config\":{}}",
      "{\"type\":\"LOG\",\"config\":{\"credentialId\":\"forged\"}}",
      "{\"type\":\"HTTP_REQUEST\",\"config\":{\"method\":\"GET\",\"url\":\"https://example.org\"}}",
      "{\"type\":\"SMTP_EMAIL\",\"config\":{\"to\":\"unknown@example.org\",\"subject\":\"Test\",\"text\":\"test\"}}",
      "{\"type\":\"SCRIPT\",\"config\":{}}",
      "{\"type\":\"JSON_MAPPER\",\"config\":{\"fields\":{\"a\":\"{{missing.id}}\"}}}",
    })
      assertThrows(IllegalArgumentException.class, () ->
        LocalModel.compile(json(START + step + "]}"), "Log a reading")
      );
  }

  @Test
  void branchMetadataCannotCreateASelfLoop() {
    var graph = LocalModel.compile(
      json(
        BRANCH.replace(
          "\"type\":\"IF\"",
          "\"type\":\"IF\",\"from\":1,\"route\":\"true\""
        )
      ),
      "temp above 65"
    ).graph();
    assertEquals("trigger", graph.at("/edges/0/source").asText());
    assertEquals("success", graph.at("/edges/0/sourceHandle").asText());
  }

  @Test
  void explainsUnsupportedFilePatternsAndNeverEchoesRawUrls() throws Exception {
    var model = new LocalModel(false);
    var controller = new Drafts(null, null, null, model);
    var reason = assertThrows(IllegalArgumentException.class, () ->
      controller.draft(
        json(
          """
          {"provider":"qwen","prompt":"Read Binary File, Move Binary Data, Function, Execute Command, If, No Op"}
          """
        )
      )
    );
    assertTrue(reason.getMessage().contains("File metadata validation"));
    for (String url : java.util.List.of(
      "https://example.com/files/{{trigger.file_data}}",
      "https://example.com/private file"
    )) {
      var problem = assertThrows(IllegalArgumentException.class, () ->
        LocalModel.compile(
          json(
            START +
              """
              {"type":"HTTP_REQUEST","config":{"method":"GET","url":"%s"}}]}
              """.formatted(url)
          ),
          url
        )
      );
      assertFalse(problem.getMessage().contains("example.com"));
      assertTrue(problem.getMessage().contains("fixed"));
    }
  }

  @Test
  void disabledModelNeverCallsAnotherProvider() throws Exception {
    var model = new LocalModel(false);
    assertFalse(model.ready());
    assertThrows(IllegalArgumentException.class, () ->
      model.generate("Log input")
    );
  }
}
