/*
 * This file is a part of Telegram X
 * Copyright © 2014 (tgx-android@pm.me)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */
package org.thunderdog.challegram.telegram;

import androidx.annotation.AnyThread;
import androidx.annotation.IntDef;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.drinkless.tdlib.TdApi;
import org.thunderdog.challegram.Log;
import org.thunderdog.challegram.data.TD;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import me.vkryl.core.lambda.Filter;
import me.vkryl.core.lambda.RunnableData;
import me.vkryl.core.lambda.RunnableInt;
import me.vkryl.core.reference.ReferenceList;
import tgx.td.ChatPosition;
import tgx.td.Td;

public final class TdlibChatList implements Comparator<TdlibChatList.Entry> {
  public static class Entry implements Comparable<Entry> {
    public final TdApi.Chat chat;
    public final TdApi.ChatList chatList;
    public TdApi.ChatPosition effectivePosition;

    public Entry (TdApi.Chat chat, TdApi.ChatList chatList, TdApi.ChatPosition position) {
      this.chat = chat;
      this.chatList = chatList;
      if (position != null) {
        this.effectivePosition = new TdApi.ChatPosition(
          position.list,
          position.order,
          position.isPinned,
          position.source
        );
      } else {
        this.effectivePosition = new TdApi.ChatPosition(chatList, 0, false, null);
      }
    }

    @Override
    public int compareTo (Entry other) {
      return this.effectivePosition.order != other.effectivePosition.order ?
        Long.compare(other.effectivePosition.order, this.effectivePosition.order) :
        Long.compare(other.chat.id, this.chat.id);
    }
  }

  @Retention(RetentionPolicy.SOURCE)
  @IntDef({
    State.END_NOT_REACHED,
    State.LOADING,
    State.END_REACHED,
    State.LOAD_FAILED
  })
  public @interface State {
    int END_NOT_REACHED = 0;
    int LOADING = 1;
    int END_REACHED = 2;
    int LOAD_FAILED = 3;
  }

  public enum LoadResult {
    PAGE,
    END,
    ERROR
  }

  private final Tdlib tdlib;
  private final TdApi.ChatList chatList;
  private final ArrayList<Entry> list = new ArrayList<>();
  private final List<RunnableData<LoadResult>> onLoadMore = new ArrayList<>();
  private final List<RunnableData<TdApi.Chat>> perChatCallbacks = new ArrayList<>();

  private volatile @State int state = State.END_NOT_REACHED;

  private final RuntimeException origin;

  TdlibChatList (Tdlib tdlib, TdApi.ChatList chatList) {
    this.tdlib = tdlib;
    this.chatList = chatList;
    this.origin = Log.generateException();
  }

  public RuntimeException origin () {
    return origin;
  }

  public TdlibChatListSlice slice (Filter<TdApi.Chat> filter) {
    return slice(filter, false, null);
  }

  public TdlibChatListSlice slice (Filter<TdApi.Chat> filter, boolean keepPositions, TdlibChatListSlice.Modifier modifier) {
    return new TdlibChatListSlice(tdlib, this, filter, keepPositions, modifier);
  }

  // Listeners API

  private final ReferenceList<ChatListListener> subscribedListeners = new ReferenceList<>();

  public void subscribeToUpdates (ChatListListener listener) {
    synchronized (subscribedListeners) {
      tdlib.listeners().subscribeToChatListUpdates(chatList, listener);
      subscribedListeners.add(listener);
    }
  }

  public void unsubscribeFromUpdates (ChatListListener listener) {
    synchronized (subscribedListeners) {
      tdlib.listeners().unsubscribeFromChatListUpdates(chatList, listener);
      subscribedListeners.remove(listener);
    }
  }

  // State API

  public boolean canLoad () {
    return state == State.END_NOT_REACHED || hasLoadFailed();
  }

  public boolean hasLoadFailed () {
    return state == State.LOAD_FAILED;
  }

  public TdApi.ChatList chatList () {
    return chatList;
  }

  public boolean isEndReached () {
    return state == State.END_REACHED;
  }

  public boolean isAvailable () {
    return totalCount() > 0;
  }

  public int totalCount () {
    return Math.max(tdlib.getTotalChatsCount(chatList), count(null));
  }

  public boolean isEmpty (@Nullable Filter<TdApi.Chat> filter) {
    return count(filter) == 0;
  }

  public int count (@Nullable Filter<TdApi.Chat> filter) {
    synchronized (list) {
      if (filter == null) {
        return list.size();
      }
      int count = 0;
      for (Entry entry : list) {
        if (filter.accept(entry.chat)) {
          count++;
        }
      }
      return count;
    }
  }

  public List<Entry> listCopy (@Nullable Filter<TdApi.Chat> filter) {
    synchronized (list) {
      return listCopyImpl(filter);
    }
  }

  private List<Entry> listCopyImpl (@Nullable Filter<TdApi.Chat> filter) {
    final List<Entry> copy = new ArrayList<>(list.size());
    for (Entry entry : list) {
      if (filter == null || filter.accept(entry.chat)) {
        copy.add(new Entry(entry.chat, entry.chatList, entry.effectivePosition));
      }
    }
    return copy;
  }

  public boolean hasUnreadMentions () {
    synchronized (list) {
      for (Entry entry : list) {
        if (entry.chat.unreadMentionCount > 0)
          return true;
      }
      return false;
    }
  }

  public boolean hasUnreadReactions () {
    synchronized (list) {
      for (Entry entry : list) {
        if (entry.chat.unreadReactionCount > 0)
          return true;
      }
      return false;
    }
  }

  public boolean hasScheduledMessages () {
    synchronized (list) {
      for (Entry entry : list) {
        if (entry.chat.hasScheduledMessages)
          return true;
      }
      return false;
    }
  }

  public boolean hasFailedMessages () {
    synchronized (list) {
      for (Entry entry : list) {
        if (TD.isFailed(entry.chat.lastMessage))
          return true;
      }
      return false;
    }
  }

  public int maxDate () {
    synchronized (list) {
      int maxDate = 0;
      for (Entry entry : list) {
        if (entry.chat.lastMessage != null) {
          maxDate = Math.max(entry.chat.lastMessage.date, maxDate);
          if (!ChatPosition.isPinned(entry.chat, chatList))
            break;
        }
      }
      return maxDate;
    }
  }

  public void iterate (RunnableData<TdApi.Chat> callback) {
    synchronized (list) {
      for (Entry entry : list) {
        callback.runWithData(entry.chat);
      }
    }
  }

  public void iterate (RunnableData<TdApi.Chat> callback, int limit, RunnableInt limitExceededCallback) {
    int count = 0;
    synchronized (list) {
      for (Entry entry : list) {
        callback.runWithData(entry.chat);
        if (++count >= limit && list.size() > 1) {
          limitExceededCallback.runWithInt(list.size() - count);
          break;
        }
      }
    }
  }

  // Load API

  @AnyThread
  void initializeList (@Nullable Filter<TdApi.Chat> filter, ChatListListener listener, @NonNull RunnableData<List<Entry>> callback, int initialChunk, Runnable onLoadInitialChunk) {
    getChats(filter, (list) -> {
      tdlib.ensureTdlibThread();
      callback.runWithData(list);
      subscribeToUpdates(listener);
    });
    loadAtLeast(filter, initialChunk, onLoadInitialChunk);
  }

  @AnyThread
  public void getChats (@Nullable Filter<TdApi.Chat> filter, @NonNull RunnableData<List<Entry>> callback) {
    if (!tdlib.inTdlibThread()) {
      tdlib.runOnTdlibThread(() -> getChats(filter, callback));
      return;
    }
    // No need to sync, as all changes are made on tdlib thread
    List<Entry> entries = listCopyImpl(filter);
    callback.runWithData(entries);
  }

  @AnyThread
  public void loadAtLeast (@Nullable Filter<TdApi.Chat> filter, int count, @Nullable Runnable after) {
    loadAtLeast(filter, count, count, after);
  }

  @AnyThread
  public void loadAtLeast (@Nullable Filter<TdApi.Chat> filter, int minCount, int desiredCount, @Nullable Runnable after) {
    if (!tdlib.inTdlibThread()) {
      tdlib.runOnTdlibThread(() -> loadAtLeast(filter, minCount, desiredCount, after));
      return;
    }
    Runnable act = new Runnable() {
      @Override
      public void run () {
        int count = count(filter);
        if (isEndReached() || count >= minCount) {
          if (after != null) {
            after.run();
          }
          return;
        }
        loadPage(desiredCount - count, result -> {
          if (result == LoadResult.PAGE) {
            run();
          } else if (after != null) {
            after.run();
          }
        });
      }
    };
    act.run();
  }

  @AnyThread
  public void loadMore (int limit, @Nullable Runnable after) {
    loadPage(limit, after != null ? result -> after.run() : null);
  }

  private void loadPage (int limit, @Nullable RunnableData<LoadResult> after) {
    if (!tdlib.inTdlibThread()) {
      tdlib.runOnTdlibThread(() -> loadPage(limit, after));
      return;
    }
    if (isEndReached()) {
      if (after != null) {
        after.runWithData(LoadResult.END);
      }
      return;
    }
    if (after != null) {
      onLoadMore.add(after);
    }
    if (state == State.LOADING) {
      return;
    }
    setState(State.LOADING);
    TdApi.LoadChats function = new TdApi.LoadChats(chatList, limit);
    if (!tdlib.sendOptional(function, Tdlib.ResultHandler.toTdlibHandler(loadHandler()))) {
      finishPage(LoadResult.ERROR, false);
    }
  }

  // PAGE is progress; END and ERROR both finish the traversal.
  @AnyThread
  public void loadAll (@NonNull RunnableData<TdApi.Chat> perChatCallback, @Nullable RunnableData<LoadResult> after) {
    if (!tdlib.inTdlibThread()) {
      tdlib.runOnTdlibThread(() -> loadAll(perChatCallback, after));
      return;
    }
    RunnableData<LoadResult> act = new RunnableData<LoadResult>() {
      @Override
      public void runWithData (LoadResult result) {
        if (result != LoadResult.PAGE) {
          perChatCallbacks.remove(perChatCallback);
        }
        if (after != null) {
          after.runWithData(result);
        }
        if (result == LoadResult.PAGE) {
          loadPage(100, this);
        }
      }
    };
    for (Entry entry : list) {
      perChatCallback.runWithData(entry.chat);
    }
    perChatCallbacks.add(perChatCallback);
    loadPage(100, act);
  }

  // List utils

  @Override
  public int compare (Entry o1, Entry o2) {
    return o1.compareTo(o2);
  }

  private int indexOfEntry (long chatId) {
    int index = 0;
    for (Entry entry : list) {
      if (entry.chat.id == chatId) {
        return index;
      }
      index++;
    }
    return -1;
  }

  // Updates handling

  @TdlibThread
  void onUpdateNewChat (TdApi.Chat chat) {
    if (chat.positions != null) {
      TdApi.ChatPosition position = ChatPosition.findPosition(chat, chatList());
      if (position != null && position.order != 0) {
        addChatToList(new Entry(chat, chatList(), position), new Tdlib.ChatChange(position, 0));
      }
    }
  }

  @TdlibThread
  void onUpdateChatPosition (TdApi.Chat chat, Tdlib.ChatChange changeInfo) {
    TdApi.ChatPosition position = changeInfo.position;
    int prevIndex = indexOfEntry(chat.id);
    if (prevIndex == -1) {
      if (position.order != 0) {
        addChatToList(new Entry(chat, chatList(), position), changeInfo);
      }
    } else if (position.order == 0) {
      removeChatFromList(prevIndex, changeInfo);
    } else {
      final Entry existingEntry;
      if (changeInfo.orderChanged()) {
        int newIndex;
        synchronized (list) {
          existingEntry = list.remove(prevIndex);
          Td.copyTo(position, existingEntry.effectivePosition);
          newIndex = Collections.binarySearch(this.list, existingEntry, this);
          if (newIndex >= 0)
            throw new IllegalStateException();
          newIndex = newIndex * -1 - 1;
          list.add(newIndex, existingEntry);
        }
        if (newIndex != prevIndex) {
          tdlib.listeners().updateChatMoved(this, existingEntry.chat, prevIndex, newIndex, changeInfo);
          return;
        }
      } else {
        existingEntry = list.get(prevIndex);
      }
      if (changeInfo.metadataChanged()) {
        tdlib.listeners().updateChatChanged(this, existingEntry.chat, prevIndex, changeInfo);
      }
    }
  }

  void clear () {
    tdlib.ensureTdlibThread();
    while (!list.isEmpty()) {
      int index = list.size() - 1;
      Entry entry = list.get(index);
      removeChatFromList(index, new Tdlib.ChatChange(new TdApi.ChatPosition(entry.effectivePosition.list, 0, false, entry.effectivePosition.source), Tdlib.ChatChange.ORDER));
    }
    finishPage(LoadResult.ERROR, true);
  }

  private void finishPage (LoadResult result, boolean cleared) {
    cancelLoadHandler();
    // Listeners may start a new page synchronously. Its callbacks belong to that request.
    List<RunnableData<LoadResult>> callbacks = new ArrayList<>(onLoadMore);
    onLoadMore.clear();
    if (cleared) {
      int oldState = state;
      state = State.END_NOT_REACHED;
      tdlib.listeners().updateChatListStateChanged(this, state, oldState);
    } else {
      setState(switch (result) {
        case PAGE -> State.END_NOT_REACHED;
        case END -> State.END_REACHED;
        case ERROR -> State.LOAD_FAILED;
      });
    }
    for (RunnableData<LoadResult> callback : callbacks) {
      callback.runWithData(result);
    }
  }

  // Load handler

  private Tdlib.CancellableResultHandler<TdApi.Ok> _loadHandler;

  private void cancelLoadHandler () {
    Tdlib.CancellableResultHandler<TdApi.Ok> handler = _loadHandler;
    _loadHandler = null;
    if (handler != null) {
      handler.cancel();
    }
  }

  private Tdlib.CancellableResultHandler<TdApi.Ok> loadHandler () {
    Tdlib.CancellableResultHandler<TdApi.Ok> handler = _loadHandler;
    if (handler == null || !handler.isPending()) {
      handler  = new Tdlib.CancellableResultHandler<>() {
        @Override
        public void act (TdApi.Ok result, @Nullable TdApi.Error error) {
          finishPage(error == null ? LoadResult.PAGE :
            error.code == 404 ? LoadResult.END : LoadResult.ERROR, false);
        }
      };
      _loadHandler = handler;
    }
    return handler;
  }

  // Internal

  @Override
  @NonNull
  public String toString () {
    return chatList +
      "(tdlib: " + tdlib +
      ", list: " + list +
      ", state: " + state +
      ')';
  }

  private void addChatToList (Entry entry, Tdlib.ChatChange changeInfo) {
    tdlib.ensureTdlibThread();
    int atIndex;
    synchronized (list) {
      atIndex = Collections.binarySearch(this.list, entry, this);
      if (atIndex >= 0)
        throw new IllegalStateException();
      atIndex = atIndex * -1 - 1;
      list.add(atIndex, entry);
    }
    for (RunnableData<TdApi.Chat> perChatCallback : perChatCallbacks) {
      perChatCallback.runWithData(entry.chat);
    }
    tdlib.listeners().updateChatAdded(this, entry.chat, atIndex, changeInfo);
  }

  private void removeChatFromList (int fromIndex, Tdlib.ChatChange changeInfo) {
    Entry entry;
    synchronized (list) {
      entry = list.remove(fromIndex);
    }
    tdlib.listeners().updateChatRemoved(this, entry.chat, fromIndex, changeInfo);
  }

  private void setState (@State int newState) {
    if (this.state != newState) {
      final int oldState = this.state;
      this.state = newState;
      tdlib.listeners().updateChatListStateChanged(this, newState, oldState);
    }
  }
}
