package com.calpano.adoc.portabletext;

import com.calpano.portabletext.Node;
import com.calpano.portabletext.ObjectNode;
import java.util.List;
import java.util.Map;

/** Nodes in fields of blocks. */
final class ObjectNodes {

    private ObjectNodes() {}

    static List<Node> nodes(Object list) {
        return new ObjectNode("x", null, Map.of("x", list)).nodes("x");
    }
}
