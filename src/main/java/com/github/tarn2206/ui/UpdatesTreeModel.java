package com.github.tarn2206.ui;

import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;

import com.github.tarn2206.tooling.Dependency;

final class UpdatesTreeModel extends DefaultTreeModel {
    private boolean onlyUpdatable;

    UpdatesTreeModel(DefaultMutableTreeNode root) {
        super(root);
    }

    boolean isOnlyUpdatable() {
        return onlyUpdatable;
    }

    void setOnlyUpdatable(boolean value) {
        onlyUpdatable = value;
        reload();
    }

    static int updateCount(DefaultMutableTreeNode node) {
        var count = node.getUserObject() instanceof Dependency dependency
                    && dependency.getLatestVersion() != null ? 1 : 0;
        for (var i = 0; i < node.getChildCount(); i++) {
            count += updateCount((DefaultMutableTreeNode)node.getChildAt(i));
        }
        return count;
    }

    @Override
    public Object getChild(Object parent, int index) {
        var node = (DefaultMutableTreeNode)parent;
        for (var i = 0; i < node.getChildCount(); i++) {
            var child = (DefaultMutableTreeNode)node.getChildAt(i);
            if ((!onlyUpdatable || updateCount(child) > 0) && index-- == 0) return child;
        }
        throw new ArrayIndexOutOfBoundsException(index);
    }

    @Override
    public int getChildCount(Object parent) {
        var node = (DefaultMutableTreeNode)parent;
        if (!onlyUpdatable) return node.getChildCount();
        var count = 0;
        for (var i = 0; i < node.getChildCount(); i++) {
            if (updateCount((DefaultMutableTreeNode)node.getChildAt(i)) > 0) count++;
        }
        return count;
    }

    @Override
    public int getIndexOfChild(Object parent, Object child) {
        for (var i = 0; i < getChildCount(parent); i++) {
            if (getChild(parent, i) == child) return i;
        }
        return -1;
    }

    @Override
    public boolean isLeaf(Object node) {
        return getChildCount(node) == 0;
    }
}
