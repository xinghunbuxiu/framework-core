package io.framework.workflow.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 最小流程图解析（ADR-0133/0145）：START/END/PASS/HUMAN/XOR/MESSAGE。 */
final class WorkflowGraph {

    private static final Set<String> TYPES =
            Set.of(
                    WorkflowCodes.NODE_START,
                    WorkflowCodes.NODE_END,
                    WorkflowCodes.NODE_PASS,
                    WorkflowCodes.NODE_HUMAN,
                    WorkflowCodes.NODE_XOR,
                    WorkflowCodes.NODE_MESSAGE);

    record Node(String id, String type, String actionId, String assigneeRef) {}

    record Edge(String from, String to, String whenPath, JsonNode whenEquals) {}

    private final Map<String, Node> nodes;

    private final Map<String, List<Edge>> outEdges;

    private WorkflowGraph(Map<String, Node> nodes, Map<String, List<Edge>> outEdges) {
        this.nodes = nodes;
        this.outEdges = outEdges;
    }

    static WorkflowGraph parse(ObjectMapper mapper, String graphJson) {
        if (graphJson == null || graphJson.isBlank())
            throw new IllegalArgumentException("graphJson is required");
        JsonNode root;
        try {
            root = mapper.readTree(graphJson);
        } catch (Exception exception) {
            throw new IllegalArgumentException("Invalid graphJson", exception);
        }
        JsonNode nodesNode = root.path("nodes");
        JsonNode edgesNode = root.path("edges");
        if (!nodesNode.isArray() || nodesNode.isEmpty())
            throw new IllegalArgumentException("graph.nodes must be a non-empty array");
        if (!edgesNode.isArray())
            throw new IllegalArgumentException("graph.edges must be an array");
        Map<String, Node> nodes = new HashMap<>();
        for (JsonNode node : nodesNode) {
            String id = text(node, "id");
            String type = text(node, "type");
            if (id == null || type == null || !TYPES.contains(type))
                throw new IllegalArgumentException("Invalid graph node");
            if (nodes.containsKey(id))
                throw new IllegalArgumentException("Duplicate node id: " + id);
            String actionId = optionalText(node, "actionId");
            String assigneeRef = optionalText(node, "assigneeRef");
            nodes.put(id, new Node(id, type, actionId, assigneeRef));
        }
        long starts =
                nodes.values().stream()
                        .filter(n -> WorkflowCodes.NODE_START.equals(n.type()))
                        .count();
        long ends =
                nodes.values().stream()
                        .filter(n -> WorkflowCodes.NODE_END.equals(n.type()))
                        .count();
        if (starts != 1 || ends < 1)
            throw new IllegalArgumentException(
                    "graph must have exactly one START and at least one END");
        Map<String, List<Edge>> out = parseEdges(edgesNode, nodes);
        return new WorkflowGraph(Map.copyOf(nodes), Map.copyOf(out));
    }

    Node start() {
        return nodes.values().stream()
                .filter(node -> WorkflowCodes.NODE_START.equals(node.type()))
                .findFirst()
                .orElseThrow();
    }

    Node require(String nodeId) {
        Node node = nodes.get(nodeId);
        if (node == null) throw new IllegalStateException("Unknown node: " + nodeId);
        return node;
    }

    String soleOutgoing(String from) {
        List<Edge> edges = outEdges.getOrDefault(from, List.of());
        if (edges.size() != 1)
            throw new IllegalStateException("Node " + from + " requires exactly one outgoing edge");
        return edges.get(0).to();
    }

    String chooseXor(String from, JsonNode context) {
        List<Edge> edges = outEdges.getOrDefault(from, List.of());
        if (edges.isEmpty())
            throw new IllegalStateException("XOR node " + from + " has no outgoing edges");
        Edge fallback = null;
        for (Edge edge : edges) {
            if (edge.whenPath() == null) {
                if (fallback != null)
                    throw new IllegalStateException(
                            "XOR node " + from + " has multiple default edges");
                fallback = edge;
                continue;
            }
            JsonNode actual = context.at(normalizePath(edge.whenPath()));
            if (actual.equals(edge.whenEquals())) return edge.to();
        }
        if (fallback == null)
            throw new IllegalStateException("XOR node " + from + " matched no edge");
        return fallback.to();
    }

    private static String normalizePath(String path) {
        if (path.startsWith("/")) return path;
        return "/" + path.replace('.', '/');
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull() || !value.isTextual() || value.asText().isBlank())
            return null;
        return value.asText().trim();
    }

    private static String optionalText(JsonNode node, String field) {
        return text(node, field);
    }

    private static Map<String, List<Edge>> parseEdges(JsonNode edgesNode, Map<String, Node> nodes) {
        Map<String, List<Edge>> out = new HashMap<>();
        for (JsonNode edge : edgesNode) {
            String from = text(edge, "from");
            String to = text(edge, "to");
            if (from == null || to == null || !nodes.containsKey(from) || !nodes.containsKey(to))
                throw new IllegalArgumentException("Invalid graph edge");
            JsonNode when = edge.get("when");
            String whenPath = null;
            JsonNode whenEquals = null;
            if (when != null && !when.isNull()) {
                whenPath = optionalText(when, "path");
                whenEquals = when.get("equals");
                if (whenPath == null || whenEquals == null || whenEquals.isMissingNode())
                    throw new IllegalArgumentException("edge.when requires path and equals");
            }
            out.computeIfAbsent(from, key -> new ArrayList<>())
                    .add(new Edge(from, to, whenPath, whenEquals));
        }
        return out;
    }
}
