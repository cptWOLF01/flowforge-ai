package com.flowforge.ai;

import static com.flowforge.common.Data.check;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPInputStream;
import org.springframework.web.bind.annotation.*;

@RestController
public class Patterns {

  record PatternRow(
    int id,
    PatternDraft.Mode mode,
    int count,
    String signature,
    int synthetic,
    String category,
    String types,
    String links,
    String search
  ) {}

  record Hit(
    int id,
    PatternDraft.Mode mode,
    String description,
    List<String> actions,
    String category,
    List<String> steps,
    String links,
    int occurrences,
    int synthetic
  ) {}

  record Results(
    int records,
    int distinct,
    int connected,
    int partial,
    int matches,
    List<Hit> items,
    List<String> suggestions
  ) {}

  static final Map<String, String> known = Map.ofEntries(
    Map.entry("webhook", "webhook"),
    Map.entry("webhooktrigger", "webhook"),
    Map.entry("manualtrigger", "manual"),
    Map.entry("crontrigger", "daily"),
    Map.entry("scheduletrigger", "daily"),
    Map.entry("cron", "hourly"),
    Map.entry("httprequest", "API"),
    Map.entry("slack", "Slack"),
    Map.entry("discord", "Discord"),
    Map.entry("emailsend", "email"),
    Map.entry("gmail", "email"),
    Map.entry("wait", "delay 5 seconds"),
    Map.entry("removeduplicates", "remove duplicates"),
    Map.entry("summarize", "summarize"),
    Map.entry("if", "condition"),
    Map.entry("filter", "filter"),
    Map.entry("merge", "merge"),
    Map.entry("github", "GitHub"),
    Map.entry("postgres", "PostgreSQL")
  );

  // Workers do not need the reference corpus.
  static class Library {

    static final List<PatternRow> rows = load();
    // Prefer compact source examples when collapsing equivalent action sets.
    static final List<PatternRow> starters = rows
      .stream()
      .filter(r -> r.mode == PatternDraft.Mode.PARTIAL)
      .sorted(Comparator.comparingInt(r -> r.types.length()))
      .toList();
    static final int records = rows.stream().mapToInt(PatternRow::count).sum();
    static final int connected = (int) rows
      .stream()
      .filter(r -> r.mode == PatternDraft.Mode.CONNECTED)
      .count();
    static final int partial = (int) rows
      .stream()
      .filter(r -> r.mode == PatternDraft.Mode.PARTIAL)
      .count();

    static List<PatternRow> load() {
      List<PatternRow> result = new ArrayList<>();
      for (String file : List.of("/patterns.tsv.gz", "/workflowbench.tsv.gz"))
        try (
          var stream = Patterns.class.getResourceAsStream(file);
          var reader = new BufferedReader(
            new InputStreamReader(
              new GZIPInputStream(Objects.requireNonNull(stream)),
              StandardCharsets.UTF_8
            )
          )
        ) {
          for (String line; (line = reader.readLine()) != null; ) {
            var parts = line.split("\t", -1);
            var mode = PatternDraft.classify(parts[3], parts[4]);
            String signature =
              mode == PatternDraft.Mode.PARTIAL
                ? Arrays.stream(parts[3].split(","))
                    .map(t ->
                      t.equalsIgnoreCase("choosefromlist") ||
                      t.equalsIgnoreCase("getitemfromlist")
                        ? "LIST_ITEM"
                        : PatternDraft.type(t)
                    )
                    .filter(PatternDraft::standalone)
                    .distinct()
                    .sorted()
                    .collect(java.util.stream.Collectors.joining(","))
                : "";
            result.add(
              new PatternRow(
                result.size(),
                mode,
                Integer.parseInt(parts[0]),
                signature,
                Integer.parseInt(parts[1]),
                parts[2],
                parts[3],
                parts[4],
                (parts[2] + " " + parts[3] + " " + signature).toLowerCase(
                  Locale.ROOT
                )
              )
            );
          }
        } catch (IOException ex) {
          throw new UncheckedIOException(ex);
        }
      return List.copyOf(result);
    }
  }

  @GetMapping("/api/v1/patterns/{id}/preview")
  PatternDraft.Preview preview(@PathVariable int id) {
    check(id >= 0 && id < Library.rows.size(), "Unknown pattern");
    return PatternDraft.preview(Library.rows.get(id));
  }

  @GetMapping("/api/v1/patterns")
  Results browse(
    @RequestParam(defaultValue = "") String q,
    @RequestParam(defaultValue = "ALL") String mode,
    @RequestParam(defaultValue = "0") int page
  ) {
    check(page >= 0 && page <= 30000 && q.length() <= 180, "Invalid search");
    check(
      Set.of("ALL", "CONNECTED", "PARTIAL", "REFERENCE").contains(mode),
      "Invalid pattern filter"
    );
    return find(q, page, 6, false, mode);
  }

  static Results find(String q, int page, int size, boolean related) {
    return find(q, page, size, related, "ALL");
  }

  // Never send raw source labels, parameters or prompts to the model.
  static String routingHint(String prompt) {
    String p = prompt.toLowerCase(Locale.ROOT);
    var wanted = new HashSet<String>();
    for (var entry : known.entrySet()) {
      String action = entry.getValue().toLowerCase(Locale.ROOT);
      if (p.contains(action) || p.contains(entry.getKey())) {
        String t = PatternDraft.type(entry.getKey());
        if (!t.isEmpty()) wanted.add(t);
      }
    }
    if (wanted.size() < 2) return "";
    for (var r : Library.rows) {
      if (r.mode != PatternDraft.Mode.CONNECTED) continue;
      var types = Arrays.stream(r.types.split(","))
        .map(PatternDraft::type)
        .toList();
      if (
        types.size() == wanted.size() &&
        types.size() <= 10 &&
        types.containsAll(wanted) &&
        types.get(0).endsWith("_TRIGGER") &&
        types.stream().allMatch(LocalModel::supports)
      ) return (
        " Optional matching routing example " +
        types +
        " with zero-based source:port:target links " +
        r.links +
        ". Follow the user's order, fields and conditions over this example. IF port 0 is true, 1 false."
      );
    }
    return "";
  }

  static Results find(
    String q,
    int page,
    int size,
    boolean related,
    String mode
  ) {
    var terms = Arrays.stream(q.toLowerCase(Locale.ROOT).split("[^a-z0-9]+"))
      .filter(
        s ->
          s.length() > 1 &&
          !Set.of(
            "the",
            "automation",
            "automate",
            "of",
            "please",
            "build",
            "template",
            "using",
            "how",
            "do",
            "can",
            "want",
            "this",
            "me",
            "that",
            "into",
            "when",
            "and",
            "then",
            "or",
            "to",
            "an",
            "with",
            "for",
            "every",
            "from",
            "if",
            "else",
            "send",
            "on",
            "by",
            "in",
            "create",
            "workflow",
            "new",
            "my",
            "is"
          ).contains(s)
      )
      .map(
        s ->
          switch (s) {
            case
              "daily",
              "hourly",
              "scheduled",
              "schedule" -> "scheduletrigger";
            case "api", "fetch", "http" -> "httprequest";
            case "mail", "emails" -> "email";
            case "payments", "payment" -> "stripe";
            case "postgresql" -> "postgres";
            case "alerts" -> "alert";
            case "tickets" -> "ticket";
            case "dates" -> "date";
            default -> s;
          }
      )
      .distinct()
      .limit(12)
      .toList();
    List<PatternRow> selected = new ArrayList<>();
    var seen = new HashSet<String>();
    int matches = 0,
      best = 0;
    for (var row : mode.equals("PARTIAL") ? Library.starters : Library.rows) {
      if (!mode.equals("ALL") && !row.mode.name().equals(mode)) continue;
      if (
        mode.equals("PARTIAL") &&
        terms.contains("count") &&
        !row.signature.contains("COUNT_ITEMS")
      ) continue;
      int score = 0;
      for (String term : terms) if (row.search.contains(term)) score++;
      if (related) {
        if (score == 0 || score < best) continue;
        if (score > best) {
          best = score;
          matches = 0;
          selected.clear();
        }
      } else if (score < terms.size()) continue;
      if (mode.equals("PARTIAL") && !seen.add(row.signature)) continue;
      if (matches++ >= page * size && selected.size() < size) selected.add(row);
    }
    var hits = new ArrayList<Hit>();
    var next = new HashMap<String, Integer>();
    for (var row : selected) {
      var steps = List.of(row.types.split(","));
      var preview =
        row.mode == PatternDraft.Mode.PARTIAL
          ? PatternDraft.preview(row)
          : null;
      var actions = new ArrayList<String>();
      if (preview != null) preview
        .draft()
        .path("nodes")
        .forEach(n -> actions.add(n.path("type").asText()));
      hits.add(
        new Hit(
          row.id,
          row.mode,
          preview == null ? "" : preview.warning(),
          preview != null
            ? actions
            : steps
                .stream()
                .map(PatternDraft::type)
                .filter(
                  t ->
                    row.mode == PatternDraft.Mode.CONNECTED ||
                    PatternDraft.standalone(t)
                )
                .distinct()
                .toList(),
          row.category,
          steps,
          row.links,
          row.count,
          row.synthetic
        )
      );
      if (!row.links.isEmpty()) for (String link : row.links.split(",")) {
        var edge = link.split(":");
        var source = steps
          .get(Integer.parseInt(edge[0]))
          .toLowerCase(Locale.ROOT);
        var dest = steps
          .get(Integer.parseInt(edge[2]))
          .toLowerCase(Locale.ROOT);
        String action = known.get(dest);
        if (
          action != null &&
          terms.stream().anyMatch(source::contains) &&
          !terms.contains(dest) &&
          Set.of(
            "Slack",
            "Discord",
            "email",
            "delay 5 seconds",
            "summarize",
            "remove duplicates"
          ).contains(action)
        ) next.merge(action, row.count, Integer::sum);
      }
    }
    var suggestions = next
      .entrySet()
      .stream()
      .sorted(
        Map.Entry.<String, Integer>comparingByValue()
          .reversed()
          .thenComparing(Map.Entry::getKey)
      )
      .limit(3)
      .map(Map.Entry::getKey)
      .toList();
    return new Results(
      Library.records,
      Library.rows.size(),
      Library.connected,
      Library.partial,
      matches,
      hits,
      suggestions
    );
  }

  // Pass only trusted vocabulary and integer adjacency, never imported text or settings.
  static String context(Results results) {
    var shapes = new ArrayList<String>();
    for (var h : results.items) {
      if (
        h.steps.size() > 18 || h.links.length() > 300 || h.links.isEmpty()
      ) continue;
      // Discard feedback loops before providing examples to the model.
      var incoming = new int[h.steps.size()];
      var neighbors = new ArrayList<List<Integer>>();
      for (int i = 0; i < incoming.length; i++) neighbors.add(
        new ArrayList<>()
      );
      for (String link : h.links.split(",")) {
        String[] edge = link.split(":");
        int target = Integer.parseInt(edge[2]);
        incoming[target]++;
        neighbors.get(Integer.parseInt(edge[0])).add(target);
      }
      var queue = new ArrayDeque<Integer>();
      for (int i = 0; i < incoming.length; i++) if (incoming[i] == 0) queue.add(
        i
      );
      int visited = 0;
      while (!queue.isEmpty()) {
        visited++;
        for (int target : neighbors.get(queue.remove()))
          if (--incoming[target] == 0) queue.add(target);
      }
      if (visited != incoming.length) continue;
      var names = h.steps
        .stream()
        .map(t -> known.getOrDefault(t.toLowerCase(Locale.ROOT), "other"))
        .toList();
      shapes.add(names + " edges(source:port:target) " + h.links);
      if (shapes.size() == 3) break;
    }
    return shapes.toString();
  }
}
