package com.github.tarn2206.ui;

import javax.swing.tree.DefaultMutableTreeNode;

import com.github.tarn2206.tooling.Dependency;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class UpdatesTreeModelTest {
    @Test
    public void filtersNestedModulesAndRestoresOriginalOrder() {
        var root = new DefaultMutableTreeNode("root");
        var empty = new DefaultMutableTreeNode("empty");
        var module = new DefaultMutableTreeNode("module");
        var current = new DefaultMutableTreeNode(new Dependency("example", "current", "1"));
        var dependency = new Dependency("example", "outdated", "1");
        dependency.setLatestVersion("2");
        var outdated = new DefaultMutableTreeNode(dependency);
        root.add(empty);
        root.add(module);
        module.add(current);
        module.add(outdated);
        var model = new UpdatesTreeModel(root);

        model.setOnlyUpdatable(true);
        assertEquals(1, model.getChildCount(root));
        assertSame(module, model.getChild(root, 0));
        assertEquals(1, model.getChildCount(module));
        assertSame(outdated, model.getChild(module, 0));
        assertEquals(0, model.getIndexOfChild(module, outdated));
        assertEquals(-1, model.getIndexOfChild(module, current));
        assertEquals(1, UpdatesTreeModel.updateCount(root));
        assertEquals(1, UpdatesTreeModel.updateCount(module));

        model.setOnlyUpdatable(false);
        assertEquals(2, model.getChildCount(root));
        assertSame(empty, model.getChild(root, 0));
        assertEquals(2, model.getChildCount(module));
        assertSame(current, model.getChild(module, 0));
    }

    @Test
    public void noUpdatesLeavesAnEmptyRoot() {
        var root = new DefaultMutableTreeNode("root");
        var dependency = new Dependency("example", "library", "1");
        dependency.setError("Cannot check version");
        root.add(new DefaultMutableTreeNode(dependency));
        var model = new UpdatesTreeModel(root);
        model.setOnlyUpdatable(true);
        assertEquals(0, UpdatesTreeModel.updateCount(root));
        assertEquals(0, model.getChildCount(root));
        assertTrue(model.isLeaf(root));
    }
}
