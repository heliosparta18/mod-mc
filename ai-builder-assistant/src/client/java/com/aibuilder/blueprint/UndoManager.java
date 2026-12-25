package com.aibuilder.blueprint;

import java.util.ArrayDeque;
import java.util.Deque;

public final class UndoManager {
	private static final int MAX_DEPTH = 10;

	private record Entry(String label, Runnable action) {
	}

	private static final Deque<Entry> STACK = new ArrayDeque<>();

	private UndoManager() {
	}

	public static void push(String label, Runnable undoAction) {
		if (undoAction == null) return;
		if (STACK.size() >= MAX_DEPTH) {
			STACK.removeLast();
		}
		STACK.push(new Entry(label, undoAction));
	}

	public static String undo() {
		if (STACK.isEmpty()) return null;
		Entry e = STACK.pop();
		e.action().run();
		return e.label();
	}

	public static boolean canUndo() {
		return !STACK.isEmpty();
	}

	public static void clear() {
		STACK.clear();
	}
}
