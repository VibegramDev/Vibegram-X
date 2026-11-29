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
 *
 * File created for forum topics support
 */
package org.thunderdog.challegram.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.util.SparseIntArray;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.drinkless.tdlib.TdApi;
import org.thunderdog.challegram.R;
import org.thunderdog.challegram.component.attach.CustomItemAnimator;
import org.thunderdog.challegram.component.chat.ChatHeaderView;
import org.thunderdog.challegram.component.chat.MessagesManager;
import org.thunderdog.challegram.component.dialogs.ChatView;
import org.thunderdog.challegram.core.Lang;
import org.thunderdog.challegram.data.TGChat;
import org.thunderdog.challegram.navigation.BackHeaderButton;
import org.thunderdog.challegram.navigation.HeaderView;
import org.thunderdog.challegram.navigation.Menu;
import org.thunderdog.challegram.navigation.MoreDelegate;
import org.thunderdog.challegram.navigation.SettingsWrapBuilder;
import org.thunderdog.challegram.navigation.TelegramViewController;
import org.thunderdog.challegram.support.ViewSupport;
import org.thunderdog.challegram.telegram.ForumTopicList;
import org.thunderdog.challegram.telegram.ForumTopicPermissions;
import org.thunderdog.challegram.telegram.ForumTopicSearch;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.telegram.TdlibCache;
import org.thunderdog.challegram.telegram.TdlibSettingsManager;
import org.thunderdog.challegram.telegram.TdlibUi;
import org.thunderdog.challegram.theme.ColorId;
import org.thunderdog.challegram.theme.Theme;
import org.thunderdog.challegram.tool.Screen;
import org.thunderdog.challegram.tool.UI;
import org.thunderdog.challegram.tool.Views;
import org.thunderdog.challegram.util.StringList;
import org.thunderdog.challegram.util.TopicIconModifier;
import org.thunderdog.challegram.v.CustomRecyclerView;
import org.thunderdog.challegram.widget.CircleButton;
import org.thunderdog.challegram.widget.ListInfoView;
import tgx.td.ChatId;
import tgx.td.MessageId;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import me.vkryl.android.AnimatorUtils;
import me.vkryl.android.widget.FrameLayoutFix;
import me.vkryl.core.StringUtils;
import me.vkryl.core.collection.IntList;
import me.vkryl.core.lambda.RunnableInt;

public class ForumTopicsController extends TelegramViewController<ForumTopicsController.Arguments> implements
  Menu, MoreDelegate, View.OnClickListener, View.OnLongClickListener,
  TdlibCache.SupergroupDataChangeListener, ChatHeaderView.Callback {

  public static class Arguments {
    public final long chatId;
    public final TdApi.Chat chat;

    public Arguments (long chatId, @Nullable TdApi.Chat chat) {
      this.chatId = chatId;
      this.chat = chat;
    }

    public Arguments (TdApi.Chat chat) {
      this.chatId = chat.id;
      this.chat = chat;
    }
  }

  public ForumTopicsController (Context context, Tdlib tdlib) {
    super(context, tdlib);
  }

  private @Nullable RunnableInt recipientPicker;

  void setRecipientPicker (RunnableInt onPick) {
    recipientPicker = onPick;
    searchInMessages = false;
  }

  private boolean pickerMode () {
    return recipientPicker != null;
  }

  private long chatId;
  private TdApi.Chat chat;
  /** Chat with a bot that has topics: no General topic, and topics can't be closed. */
  private boolean isBotForum;

  private FrameLayoutFix contentView;
  private CustomRecyclerView recyclerView;
  private ForumTopicsAdapter adapter;
  private ItemTouchHelper pinReorderTouchHelper;
  private ListInfoView emptyView;
  private CircleButton createTopicButton;
  private ChatHeaderView headerCell;

  private List<TdApi.ForumTopic> topics;
  private List<TdApi.ForumTopic> allTopics; // For restoring after search
  private ForumTopicList topicList;
  private final Runnable topicListListener = this::onTopicListChanged;
  private boolean pinReorderEnabled;
  private final java.util.Set<Integer> selectedTopics = new java.util.HashSet<>();
  private boolean reorderingPins;
  private boolean knownIsForum = true;
  private String currentSearchQuery;
  private boolean searchInMessages = true; // Toggle between topic name search and message search (default: messages)
  private List<TopicMessageSearchResult> messageSearchResults = new ArrayList<>();
  private List<TopicMessageSearchResult> unfilteredMessageResults = new ArrayList<>(); // Store original unfiltered results
  private boolean isSearchingMessages = false;
  private long lastSearchMessageId = 0; // For message search pagination
  private boolean canLoadMoreMessages = false;
  private java.util.Set<Long> selectedFilterTopicIds = new java.util.HashSet<>(); // Empty = all topics
  private CircleButton filterTopicButton;
  private boolean navigatedFromSearch = false; // Track if we navigated to a topic from search results

  private static final int RESULTS_PER_PAGE = 100;
  private static final long SEARCH_DELAY_MS = 300;
  private static final int MAX_AUTO_RETRY = 3;  // Max auto-retry when filtered results empty
  /** Id of the latest message search request: results of older ones are dropped. */
  private int searchRequestId;
  private Runnable pendingSearch;
  private int filterAutoRetryCount = 0;  // Track auto-retry attempts
  private java.util.Set<Long> pendingFilterTopicIds = null;  // Filter to apply after loading more

  @Override
  protected boolean allowLeavingSearchMode () {
    // Prevent leaving search mode if we navigated to a search result and are returning
    if (navigatedFromSearch && searchInMessages && !messageSearchResults.isEmpty()) {
      return false;
    }
    return true;
  }

  @Override
  public void setArguments (Arguments args) {
    super.setArguments(args);
    this.chatId = args.chatId;
    this.chat = args.chat;
    this.isBotForum = tdlib.isBotForum(chatId);
  }

  @Override
  public int getId () {
    return R.id.controller_forumTopics;
  }

  @Override
  public CharSequence getName () {
    if (chat != null) {
      return chat.title;
    }
    return Lang.getString(R.string.Topics);
  }

  @Override
  protected int getBackButton () {
    return BackHeaderButton.TYPE_BACK;
  }

  @Override
  public View getCustomHeaderCell () {
    return pickerMode() ? null : headerCell;
  }

  @Override
  protected int getMenuId () {
    return R.id.menu_search;
  }

  @Override
  protected int getSelectMenuId () {
    return R.id.menu_forumTopicSelection;
  }

  @Override
  protected int getSearchMenuId () {
    return R.id.menu_clear;
  }

  @Override
  public void fillMenuItems (int id, HeaderView header, LinearLayout menu) {
    if (id == R.id.menu_search) {
      header.addSearchButton(menu, this);
      if (pickerMode()) {
        View retry = header.addButton(menu, R.id.menu_btn_retry, R.drawable.baseline_sync_problem_24,
          49f, this, getHeaderIconColorId());
        retry.setContentDescription(Lang.getString(R.string.vg_RetryLoadingTopics));
        retry.setVisibility(topicList.hasLoadError() ? View.VISIBLE : View.GONE);
      } else {
        header.addMoreButton(menu, this);
      }
    } else if (id == R.id.menu_forumTopicSelection) {
      header.addMoreButton(menu, this);
    } else if (id == R.id.menu_clear) {
      // Add toggle button before clear button (left of clear)
      // baseline_chat_bubble_24 for messages mode, baseline_forum_24 for topics mode
      if (!pickerMode()) {
        header.addButton(menu, R.id.btn_searchModeToggle,
          searchInMessages ? R.drawable.baseline_chat_bubble_24 : R.drawable.baseline_forum_24,
          getHeaderIconColorId(), this, Screen.dp(49f));
      }
      header.addClearButton(menu, this);
    }
  }

  @Override
  public void onMenuItemPressed (int id, View view) {
    if (id == R.id.menu_btn_search) {
      pinReorderEnabled = false;
      openSearchMode();
    } else if (id == R.id.menu_btn_clear) {
      clearSearchInput();
    } else if (id == R.id.menu_btn_retry && pickerMode()) {
      retryTopics();
    } else if (pickerMode()) {
      return;
    } else if (id == R.id.btn_searchModeToggle) {
      toggleSearchMode();
    } else if (id == R.id.menu_btn_more) {
      if (inSelectMode()) {
        showSelectedTopicActions();
        return;
      }
      if (pinReorderEnabled) {
        showMore(new int[] {R.id.btn_done}, new String[] {Lang.getString(R.string.Done)});
        return;
      }
      IntList ids = new IntList(2);
      IntList icons = new IntList(2);
      StringList strings = new StringList(2);

      if (topicList != null && topicList.hasLoadError()) {
        ids.append(R.id.btn_retry);
        icons.append(R.drawable.baseline_sync_problem_24);
        strings.append(R.string.vg_RetryLoadingTopics);
      }

      // View as tabs option
      ids.append(R.id.btn_viewAsTabs);
      icons.append(R.drawable.baseline_swap_horiz_24);
      strings.append(R.string.ViewAsTabs);

      ids.append(R.id.btn_viewAsChat);
      icons.append(R.drawable.baseline_chat_bubble_24);
      strings.append(isBotForum ? R.string.DirectMessagesAll : R.string.ViewAsChat);

      showMore(ids.get(), strings.get(), icons.get(), 0);
    }
  }

  @Override
  protected void onEnterSearchMode () {
    super.onEnterSearchMode();
    if (pickerMode()) createTopicButton.setVisibility(View.GONE);
  }

  @Override
  protected void onLeaveSearchMode () {
    navigatedFromSearch = false; // Reset navigation flag when leaving search
    cancelMessageSearch();
    cancelTopicSearch();
    currentSearchQuery = null;
    searchInMessages = !pickerMode(); // The recipient picker searches topic names only.
    messageSearchResults.clear();
    unfilteredMessageResults.clear();
    selectedFilterTopicIds.clear();
    updateFilterFabVisibility();
    if (pickerMode() && isBotForum) createTopicButton.setVisibility(View.VISIBLE);
    if (allTopics != null) {
      topics.clear();
      topics.addAll(allTopics);
      adapter.setTopics(topics, null);
      updateEmptyView();
    }
  }

  @Override
  protected void onSearchInputChanged (String query) {
    super.onSearchInputChanged(query);
    String cleanQuery = query != null ? query.trim() : "";
    if (StringUtils.equalsOrBothEmpty(cleanQuery, currentSearchQuery)) {
      return;
    }
    currentSearchQuery = cleanQuery;
    runSearch();
  }

  private void toggleSearchMode () {
    searchInMessages = !searchInMessages;
    if (headerView != null) {
      headerView.updateButton(R.id.menu_clear, R.id.btn_searchModeToggle, View.VISIBLE,
        searchInMessages ? R.drawable.baseline_chat_bubble_24 : R.drawable.baseline_forum_24);
    }
    runSearch();
  }

  private void runSearch () {
    cancelTopicSearch();
    selectedFilterTopicIds.clear();
    unfilteredMessageResults.clear();
    if (searchInMessages) {
      searchMessages(currentSearchQuery);
    } else {
      cancelMessageSearch();
    }
    updateTopicSearchRows();
    updateFilterFabVisibility();
    if (!StringUtils.isEmpty(currentSearchQuery)) {
      int requestId = topicSearchRequestId;
      String query = currentSearchQuery;
      pendingTopicSearch = () -> {
        pendingTopicSearch = null;
        tdlib.send(new TdApi.GetForumTopics(chatId, query, 0, false, false, 0, 0, 0, SEARCH_TOPICS_LIMIT),
          (found, error) -> runOnUiThreadOptional(() -> {
            if (requestId != topicSearchRequestId) return;
            if (found != null) remoteTopicMatches = Arrays.asList(found.topics);
            updateTopicSearchRows();
          }));
      };
      runOnUiThread(pendingTopicSearch, SEARCH_DELAY_MS);
    }
  }

  private static final int SEARCH_TOPICS_LIMIT = 50;
  private int topicSearchRequestId;
  private Runnable pendingTopicSearch;
  private List<TdApi.ForumTopic> remoteTopicMatches = Collections.emptyList();

  private void cancelTopicSearch () {
    ++topicSearchRequestId;
    if (pendingTopicSearch != null) {
      removeCallbacks(pendingTopicSearch);
      pendingTopicSearch = null;
    }
    remoteTopicMatches = Collections.emptyList();
  }

  private void updateTopicSearchRows () {
    if (allTopics == null || adapter == null) return;
    // Merge before filtering visibility: a newer hidden topic must mask an older remote match.
    List<TdApi.ForumTopic> matches = ForumTopicSearch.matches(pickerMode() ? topicList.items() : allTopics, remoteTopicMatches, currentSearchQuery,
      isBotForum, topicList::isRemoved);
    if (searchInMessages) {
      adapter.setTitleMatches(selectedFilterTopicIds.isEmpty() ? matches : Collections.emptyList());
      updateEmptyViewForMessageSearch();
    } else {
      topics.clear();
      topics.addAll(StringUtils.isEmpty(currentSearchQuery) ? allTopics : topicsForView(matches));
      adapter.setTopics(topics, currentSearchQuery);
      updateEmptyView();
    }
  }

  private void cancelMessageSearch () {
    ++searchRequestId;
    if (pendingSearch != null) {
      removeCallbacks(pendingSearch);
      pendingSearch = null;
    }
    if (isSearchingMessages) {
      isSearchingMessages = false;
      setClearButtonSearchInProgress(false);
    }
    pendingFilterTopicIds = null;
  }

  private void searchMessages (String query) {
    cancelMessageSearch();
    final int requestId = searchRequestId;
    lastSearchMessageId = 0;
    canLoadMoreMessages = false;
    messageSearchResults.clear();
    adapter.setMessageSearchResults(messageSearchResults, query);
    if (StringUtils.isEmpty(query)) {
      updateEmptyView();
      return;
    }
    isSearchingMessages = true;
    emptyView.setVisibility(View.VISIBLE);
    emptyView.showInfo(Lang.getString(R.string.LoadingTopics));
    setClearButtonSearchInProgress(true);
    pendingSearch = () -> {
      pendingSearch = null;
      loadMessagePage(requestId, query, 0, false);
    };
    runOnUiThread(pendingSearch, SEARCH_DELAY_MS);
  }

  private void loadMessagePage (int requestId, String query, long fromMessageId, boolean isAppending) {
    tdlib.client().send(new TdApi.SearchChatMessages(chatId, null, query, null, fromMessageId, 0, RESULTS_PER_PAGE, null), result -> {
      final TdApi.FoundChatMessages foundMessages = result.getConstructor() == TdApi.FoundChatMessages.CONSTRUCTOR ? (TdApi.FoundChatMessages) result : null;
      runOnUiThreadOptional(() -> {
        if (requestId != searchRequestId) {
          return;
        }
        if (foundMessages != null) {
          lastSearchMessageId = foundMessages.nextFromMessageId;
          canLoadMoreMessages = foundMessages.nextFromMessageId != 0 && foundMessages.nextFromMessageId != fromMessageId;
        } else {
          canLoadMoreMessages = false;
        }
        final java.util.Set<Long> filterToApply = pendingFilterTopicIds;
        processMessageSearchResults(requestId, foundMessages != null ? foundMessages.messages : new TdApi.Message[0], query, isAppending, () -> {
          if (filterToApply != null && !filterToApply.isEmpty()) {
            applyTopicFilter(filterToApply, true);
          }
        });
      });
    });
  }

  private void loadMoreMessages () {
    if (isSearchingMessages || !canLoadMoreMessages || StringUtils.isEmpty(currentSearchQuery)) {
      return;
    }
    isSearchingMessages = true;
    loadMessagePage(searchRequestId, currentSearchQuery, lastSearchMessageId, true);
  }

  private void processMessageSearchResults (int requestId, TdApi.Message[] messages, String query, boolean append, Runnable after) {
    Map<Long, TdApi.ForumTopic> topicCache = new HashMap<>();
    java.util.Set<Long> topicIdsToFetch = new java.util.HashSet<>();
    for (TdApi.Message message : messages) {
      long topicId = 0;
      if (message.topicId instanceof TdApi.MessageTopicForum) {
        topicId = ((TdApi.MessageTopicForum) message.topicId).forumTopicId;
      }
      if (topicId != 0 && !topicCache.containsKey(topicId) && !topicIdsToFetch.contains(topicId)) {
        int index = allTopics != null ? indexOfTopic(allTopics, (int) topicId) : -1;
        if (index != -1) {
          topicCache.put(topicId, allTopics.get(index));
        } else {
          topicIdsToFetch.add(topicId);
        }
      }
    }

    if (topicIdsToFetch.isEmpty()) {
      buildFlatMessageResults(messages, topicCache, query, append);
      after.run();
      return;
    }

    int[] pending = {topicIdsToFetch.size()};
    for (Long topicId : topicIdsToFetch) {
      tdlib.topics().refreshTopic(chatId, topicId.intValue(), topic -> {
        runOnUiThreadOptional(() -> {
          if (topic != null) {
            topicCache.put(topicId, topic);
          }
          if (--pending[0] == 0 && requestId == searchRequestId) {
            buildFlatMessageResults(messages, topicCache, query, append);
            after.run();
          }
        });
      });
    }
  }

  private void buildFlatMessageResults (TdApi.Message[] messages, Map<Long, TdApi.ForumTopic> topicCache, String query, boolean append) {
    List<TopicMessageSearchResult> results = new ArrayList<>();
    for (TdApi.Message message : messages) {
      long topicId = 0;
      if (message.topicId != null && message.topicId instanceof TdApi.MessageTopicForum) {
        topicId = ((TdApi.MessageTopicForum) message.topicId).forumTopicId;
      }
      TdApi.ForumTopic topic = topicCache.get(topicId);
      if (topic != null) {
        results.add(new TopicMessageSearchResult(topic, message, query));
      }
    }
    finalizeMessageSearchResults(results, query, append);
  }

  private void finalizeMessageSearchResults (List<TopicMessageSearchResult> results, String query, boolean append) {
    isSearchingMessages = false;
    setClearButtonSearchInProgress(false);
    if (!append) {
      // New search - store in unfiltered list and reset filter
      unfilteredMessageResults.clear();
      unfilteredMessageResults.addAll(results);
      selectedFilterTopicIds.clear();
      messageSearchResults.clear();
      messageSearchResults.addAll(results);
    } else {
      // Pagination - add to unfiltered list
      unfilteredMessageResults.addAll(results);
      // If filter is active, only add results that match
      if (!selectedFilterTopicIds.isEmpty()) {
        for (TopicMessageSearchResult result : results) {
          long topicId = result.topic.info.forumTopicId;
          if (selectedFilterTopicIds.contains(topicId)) {
            messageSearchResults.add(result);
          }
        }
      } else {
        messageSearchResults.addAll(results);
      }
    }

    if (append && !results.isEmpty()) {
      // Notify only about new items for better performance
      int insertedCount = (!selectedFilterTopicIds.isEmpty())
        ? (int) results.stream().filter(r -> selectedFilterTopicIds.contains((long) r.topic.info.forumTopicId)).count()
        : results.size();
      if (insertedCount > 0) {
        adapter.notifyItemRangeInserted(adapter.titleMatches.size() + messageSearchResults.size() - insertedCount, insertedCount);
      }
    } else {
      adapter.setMessageSearchResults(messageSearchResults, query);
    }
    updateEmptyViewForMessageSearch();

    // Show filter FAB when there are results
    updateFilterFabVisibility();
  }

  private void updateEmptyViewForMessageSearch () {
    if (adapter.getItemCount() == 0) {
      emptyView.setVisibility(View.VISIBLE);
      emptyView.showInfo(Lang.getString(isSearchingMessages ? R.string.LoadingTopics : R.string.NoMessagesFound));
    } else {
      emptyView.setVisibility(View.GONE);
    }
  }

  private void updateFilterFabVisibility () {
    if (filterTopicButton == null) return;

    // Show filter FAB only when in message search mode with results
    boolean shouldShow = searchInMessages && !unfilteredMessageResults.isEmpty() && inSearchMode();
    filterTopicButton.setVisibility(shouldShow ? View.VISIBLE : View.GONE);

    // Reset FAB color if filter was cleared
    if (!shouldShow || selectedFilterTopicIds.isEmpty()) {
      filterTopicButton.init(R.drawable.baseline_tune_24, 56f, 4f, ColorId.circleButtonRegular, ColorId.circleButtonRegularIcon);
    }
  }

  @Override
  public boolean performOnBackPressed (boolean fromTop, boolean commit) {
    if (inSelectMode()) {
      if (commit) closeSelectMode();
      return true;
    }
    if (pinReorderEnabled) {
      if (commit) pinReorderEnabled = false;
      return true;
    }
    if (inSearchMode()) {
      if (commit) {
        closeSearchMode(null);
      }
      return true;
    }
    return super.performOnBackPressed(fromTop, commit);
  }

  @Override
  protected View onCreateView (Context context) {
    contentView = new FrameLayoutFix(context);
    contentView.setLayoutParams(FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    ViewSupport.setThemedBackground(contentView, ColorId.filling, this);

    if (!pickerMode()) {
      headerCell = new ChatHeaderView(context, tdlib, this);
      headerCell.setCallback(this);
      // Leave room for both header actions.
      headerCell.setInnerMargins(Screen.dp(56f), Screen.dp(104f));
      if (chat != null) {
        headerCell.setChat(tdlib, chat, null, null);
        if (isBotForum) {
          // Bots type in topics, and the topic rows already show it.
          headerCell.removeChatStatus();
        }
      }
    }

    topics = new ArrayList<>();
    adapter = new ForumTopicsAdapter(this);
    adapter.setTopics(topics, null);

    recyclerView = new CustomRecyclerView(context);
    recyclerView.setLayoutParams(FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    recyclerView.setLayoutManager(new LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false));
    recyclerView.setAdapter(adapter);
    recyclerView.setItemAnimator(new CustomItemAnimator(AnimatorUtils.DECELERATE_INTERPOLATOR, 180l));
    // Admin-only drag-reorder of PINNED topics (#845). Drag is restricted to the
    // contiguous pinned prefix; on drop we send TdApi.SetPinnedForumTopics with the
    // new order. canManageTopics() is the same gate used for pin/unpin.
    if (!pickerMode()) {
      pinReorderTouchHelper = new ItemTouchHelper(new PinReorderCallback());
      pinReorderTouchHelper.attachToRecyclerView(recyclerView);
    }
    recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
      @Override
      public void onScrolled (@NonNull RecyclerView recyclerView, int dx, int dy) {
        LinearLayoutManager manager = (LinearLayoutManager) recyclerView.getLayoutManager();
        if (manager == null) return;

        int lastVisible = manager.findLastVisibleItemPosition();

        if (adapter.isMessageSearchMode) {
          if (canLoadMoreMessages && !isSearchingMessages && lastVisible >= adapter.getItemCount() - 5) {
            loadMoreMessages();
          }
        } else if (topicList != null && lastVisible >= 0 && lastVisible >= topics.size() - 5) {
          topicList.loadMore();
        }
      }
    });

    emptyView = new ListInfoView(context);
    emptyView.setLayoutParams(FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    emptyView.showInfo(Lang.getString(R.string.LoadingTopics));

    contentView.addView(recyclerView);
    contentView.addView(emptyView);

    // Create topic FAB button
    int padding = Screen.dp(4f);
    FrameLayoutFix.LayoutParams fabParams = FrameLayoutFix.newParams(
      Screen.dp(56f) + padding * 2,
      Screen.dp(56f) + padding * 2,
      Gravity.RIGHT | Gravity.BOTTOM
    );
    fabParams.rightMargin = fabParams.bottomMargin = Screen.dp(16f) - padding;

    createTopicButton = new CircleButton(context);
    createTopicButton.setId(R.id.btn_createTopic);
    createTopicButton.setOnClickListener(this);
    createTopicButton.init(R.drawable.baseline_add_24, 56f, 4f, ColorId.circleButtonRegular, ColorId.circleButtonRegularIcon);
    createTopicButton.setLayoutParams(fabParams);
    addThemeInvalidateListener(createTopicButton);
    contentView.addView(createTopicButton);
    if (pickerMode() && isBotForum) {
      createTopicButton.setContentDescription(Lang.getString(tdlib.canManageBotForumTopics(chatId) ? R.string.NewTopic : R.string.NewChat));
    }
    createTopicButton.setVisibility((pickerMode() ? isBotForum : canCreateTopics()) ? View.VISIBLE : View.GONE);

    // Filter topic FAB button (positioned above create button)
    FrameLayoutFix.LayoutParams filterFabParams = FrameLayoutFix.newParams(
      Screen.dp(56f) + padding * 2,
      Screen.dp(56f) + padding * 2,
      Gravity.RIGHT | Gravity.BOTTOM
    );
    filterFabParams.rightMargin = Screen.dp(16f) - padding;
    filterFabParams.bottomMargin = Screen.dp(80f) - padding; // Above create button

    filterTopicButton = new CircleButton(context);
    filterTopicButton.setId(R.id.btn_filterTopic);
    filterTopicButton.setOnClickListener(this);
    filterTopicButton.init(R.drawable.baseline_tune_24, 56f, 4f, ColorId.circleButtonRegular, ColorId.circleButtonRegularIcon);
    filterTopicButton.setLayoutParams(filterFabParams);
    addThemeInvalidateListener(filterTopicButton);
    contentView.addView(filterTopicButton);
    // Initially hidden - show only during message search mode
    filterTopicButton.setVisibility(View.GONE);

    TdApi.Supergroup supergroup = tdlib.chatToSupergroup(chatId);
    if (supergroup != null) {
      knownIsForum = supergroup.isForum;
    }
    if (!pickerMode() && ChatId.isSupergroup(chatId)) {
      tdlib.cache().subscribeToSupergroupUpdates(ChatId.toSupergroupId(chatId), this);
    }
    topicList = tdlib.topics().list(chatId);
    topicList.addListener(topicListListener);
    onTopicListChanged();

    return pickerMode() ? wrapRecipientPicker(contentView) : contentView;
  }

  private View wrapRecipientPicker (FrameLayoutFix listContent) {
    FrameLayoutFix screen = new FrameLayoutFix(context());
    screen.setLayoutParams(FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    ViewSupport.setThemedBackground(screen, ColorId.filling, this);
    FrameLayoutFix.LayoutParams params = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    params.topMargin = HeaderView.getSize(false);
    screen.addView(listContent, params);
    headerView = new HeaderView(context());
    headerView.initWithSingleController(this, false);
    getSearchHeaderView(headerView);
    screen.addView(headerView);
    return screen;
  }

  @Override
  public void dispatchSystemInsets (View parentView, ViewGroup.MarginLayoutParams originalParams, Rect legacyInsets, Rect insets, Rect insetsWithoutIme, Rect systemInsets, Rect systemInsetsWithoutIme, boolean fitsSystemWindows) {
    super.dispatchSystemInsets(parentView, originalParams, legacyInsets, insets, insetsWithoutIme, systemInsets, systemInsetsWithoutIme, fitsSystemWindows);
    if (pickerMode()) {
      originalParams.setMargins(0, 0, 0, 0);
      parentView.setPadding(insets.left, insets.top, insets.right, insets.bottom);
    }
  }

  @Override
  public void destroy () {
    super.destroy();
    cancelTopicSearch();
    if (pendingSearch != null) {
      removeCallbacks(pendingSearch);
      pendingSearch = null;
    }
    if (recyclerView != null) {
      for (int i = 0; i < recyclerView.getChildCount(); i++) {
        View child = recyclerView.getChildAt(i);
        if (child instanceof ChatView) {
          ForumTopicViewHolder.unbind((ChatView) child);
        }
      }
    }
    Views.destroyRecyclerView(recyclerView);
    if (topicList != null) {
      topicList.removeListener(topicListListener);
      if (!pickerMode() && ChatId.isSupergroup(chatId)) {
        tdlib.cache().unsubscribeFromSupergroupUpdates(ChatId.toSupergroupId(chatId), this);
      }
    }
  }

  @Override
  public void onMoreItemPressed (int id) {
    if (pickerMode()) return;
    if (id == R.id.btn_done && pinReorderEnabled) {
      pinReorderEnabled = false;
    } else if (id == R.id.btn_retry) {
      topicList.retry();
    } else if (id == R.id.btn_viewAsTabs) {
      // Save preference for tabs view
      tdlib.settings().setForumViewPreference(chatId, TdlibSettingsManager.FORUM_VIEW_TABS);
      MessagesController tabsController = ForumTopicTabs.newController(this, chat, null, 0);
      tabsController.addOneShotFocusListener(() -> {
        tabsController.destroyStackItemAt(tabsController.stackSize() - 2);
      });
      navigateTo(tabsController);
    } else if (id == R.id.btn_viewAsChat && isBotForum) {
      // Chats with bots have no such setting
      openBotForumWholeChat();
    } else if (id == R.id.btn_viewAsChat) {
      // Set viewAsTopics to false and open as unified chat
      tdlib.client().send(new TdApi.ToggleChatViewAsTopics(chatId, false), result -> {
        if (result.getConstructor() == TdApi.Ok.CONSTRUCTOR) {
          tdlib.ui().post(() -> {
            // Create MessagesController directly to prevent re-opening in tabs mode
            MessagesController messagesController = new MessagesController(context, tdlib);
            messagesController.setArguments(new MessagesController.Arguments(null, chat, null, null, null, 0, null));
            // Remove this controller from stack after transition
            messagesController.addOneShotFocusListener(() -> {
              messagesController.destroyStackItemAt(messagesController.stackSize() - 2);
            });
            navigateTo(messagesController);
          });
        }
      });
    }
  }

  /**
   * The whole chat with a bot opens above the topics, as the «All» tab: a message sent there
   * starts a new topic.
   */
  private void openBotForumWholeChat () {
    MessagesController messagesController = new MessagesController(context, tdlib);
    messagesController.setArguments(
      new MessagesController.Arguments(null, chat, null, null, null, 0, null)
    );
    navigateTo(messagesController);
  }

  @Override
  public void onChatHeaderClick () {
    if (chat != null && !inSelectMode()) {
      ProfileController controller = new ProfileController(context, tdlib);
      controller.setShareCustomHeaderView(true);
      controller.setArguments(new ProfileController.Args(chat, null, false));
      navigateTo(controller);
    }
  }

  /** The topic list is shown as is: no topic name search, no message search. */
  private boolean isShowingAllTopics () {
    return adapter != null && !adapter.isMessageSearchMode && StringUtils.isEmpty(adapter.highlightQuery);
  }

  private void onTopicListChanged () {
    if (isDestroyed() || reorderingPins) {
      return;
    }
    allTopics = topicsForView(topicList.items());
    if (pickerMode() && allTopics.isEmpty()) topicList.loadMore();
    if (pickerMode() && headerView != null) {
      headerView.updateButton(R.id.menu_search, R.id.menu_btn_retry,
        button -> button.setVisibility(topicList.hasLoadError() ? View.VISIBLE : View.GONE));
    }
    if (adapter == null) return;
    if (!isShowingAllTopics()) {
      updateTopicSearchRows();
      return;
    }
    final List<TdApi.ForumTopic> oldTopics = new ArrayList<>(topics);
    topics.clear();
    topics.addAll(allTopics);
    DiffUtil.calculateDiff(new DiffUtil.Callback() {
      @Override
      public int getOldListSize () {
        return oldTopics.size();
      }

      @Override
      public int getNewListSize () {
        return topics.size();
      }

      @Override
      public boolean areItemsTheSame (int oldItemPosition, int newItemPosition) {
        return oldTopics.get(oldItemPosition).info.forumTopicId == topics.get(newItemPosition).info.forumTopicId;
      }

      @Override
      public boolean areContentsTheSame (int oldItemPosition, int newItemPosition) {
        return oldTopics.get(oldItemPosition) == topics.get(newItemPosition);
      }
    }).dispatchUpdatesTo(adapter);
    int before = selectedTopics.size();
    for (java.util.Iterator<Integer> i = selectedTopics.iterator(); i.hasNext(); ) {
      int id = i.next();
      if (topicList.isRemoved(id) || indexOfTopic(topics, id) < 0) i.remove();
    }
    if (selectedTopics.size() != before) {
      if (selectedTopics.isEmpty()) closeSelectMode();
      else setSelectedCount(selectedTopics.size());
    }
    updateEmptyView();
  }

  private void updateEmptyView () {
    if (topics.isEmpty()) {
      emptyView.setVisibility(View.VISIBLE);
      if (isShowingAllTopics() && topicList != null && topicList.hasLoadError()) {
        emptyView.showInfo(Lang.getString(R.string.vg_RetryLoadingTopics), v -> retryTopics());
      } else {
        emptyView.showInfo(Lang.getString(isShowingAllTopics() && topicList != null && topicList.isLoading() ?
          R.string.LoadingTopics : R.string.NoTopics));
      }
    } else {
      emptyView.setVisibility(View.GONE);
    }
  }

  private void retryTopics () {
    topicList.retry();
    if (pickerMode()) onTopicListChanged();
  }

  private List<TdApi.ForumTopic> topicsForView (List<TdApi.ForumTopic> source) {
    if (!pickerMode()) return source;
    List<TdApi.ForumTopic> result = new ArrayList<>(source.size());
    for (TdApi.ForumTopic topic : source) {
      if (!topic.info.isHidden) result.add(topic);
    }
    return result;
  }

  @Nullable TdApi.ForumTopic recipientTopic (int topicId) {
    if (topicList.isRemoved(topicId)) return null;
    // Prefer live state, including a topic that became hidden or closed since search returned.
    for (TdApi.ForumTopic topic : topicList.items()) {
      if (topic.info.forumTopicId == topicId) return topic;
    }
    for (TdApi.ForumTopic topic : remoteTopicMatches) {
      if (topic.info.forumTopicId == topicId) return topic;
    }
    return null;
  }

  boolean canPickTopic (TdApi.ForumTopicInfo info) {
    return info.chatId == chatId && !info.isHidden && (!isBotForum || !info.isGeneral) &&
      (!info.isClosed || ForumTopicPermissions.canClose(isBotForum, tdlib.chatStatus(chatId), info));
  }

  @Override
  public void onClick (View v) {
    if (recipientPicker != null) {
      if (v.getId() == R.id.btn_createTopic && isBotForum) {
        recipientPicker.runWithInt(0); // A bot conversation starts only if the user sends afterwards.
      } else if (v.getTag() instanceof TdApi.ForumTopic) {
        recipientPicker.runWithInt(((TdApi.ForumTopic) v.getTag()).info.forumTopicId);
      }
      return;
    }
    if (pinReorderEnabled) return;
    if (inSelectMode()) {
      if (v.getTag() instanceof TdApi.ForumTopic) toggleTopicSelection((TdApi.ForumTopic) v.getTag());
      return;
    }
    int id = v.getId();
    if (id == R.id.btn_createTopic) {
      if (isBotForum) {
        // As in the official app, a topic of a bot starts with the first message, not a name
        openBotForumWholeChat();
      } else {
        showCreateTopicDialog();
      }
      return;
    }
    if (id == R.id.btn_filterTopic) {
      showTopicFilterOptions();
      return;
    }
    Object tag = v.getTag();
    if (tag instanceof TopicMessageSearchResult) {
      TopicMessageSearchResult result = (TopicMessageSearchResult) tag;
      openTopicAtMessage(result.topic, result.foundMessage);
    } else if (tag instanceof TdApi.ForumTopic) {
      TdApi.ForumTopic topic = (TdApi.ForumTopic) tag;
      openTopic(topic);
    }
  }

  @Override
  public boolean onLongClick (View v) {
    if (pickerMode()) return false;
    Object tag = v.getTag();
    if (tag instanceof TdApi.ForumTopic) {
      TdApi.ForumTopic topic = (TdApi.ForumTopic) tag;
      if (inSelectMode()) toggleTopicSelection(topic);
      else showTopicOptions(topic);
      return true;
    }
    return false;
  }

  private void openTopic (TdApi.ForumTopic topic) {
    MessagesController controller = new MessagesController(context, tdlib);

    // Calculate highlight position based on topic's last read message
    MessageId highlightMessageId = null;
    int highlightMode = MessagesManager.HIGHLIGHT_MODE_NONE;

    if (topic.unreadCount > 0 && topic.lastReadInboxMessageId != 0) {
      // There are unread messages - scroll to first unread
      highlightMessageId = new MessageId(chatId, topic.lastReadInboxMessageId);
      highlightMode = MessagesManager.HIGHLIGHT_MODE_UNREAD;
    } else if (topic.lastReadInboxMessageId == 0 && topic.unreadCount > 0) {
      // No messages have been read yet - scroll to beginning
      highlightMessageId = new MessageId(chatId, MessageId.MIN_VALID_ID);
      highlightMode = MessagesManager.HIGHLIGHT_MODE_UNREAD;
    }
    // If all messages are read (unreadCount == 0), highlightMessageId stays null
    // which will open at the bottom (most recent messages)

    MessagesController.Arguments args = new MessagesController.Arguments(
      null, // chatList
      chat,
      null, // threadInfo - will use topicId instead
      new TdApi.MessageTopicForum(topic.info.forumTopicId),
      highlightMessageId,
      highlightMode,
      null // filter
    );
    args.setForumTopic(topic);
    controller.setArguments(args);
    navigateTo(controller);
  }

  private void openTopicAtMessage (TdApi.ForumTopic topic, TdApi.Message message) {
    MessagesController controller = new MessagesController(context, tdlib);

    // Navigate to the specific found message with highlight
    MessageId highlightMessageId = new MessageId(chatId, message.id);
    int highlightMode = MessagesManager.HIGHLIGHT_MODE_NORMAL;

    MessagesController.Arguments args = new MessagesController.Arguments(
      null, // chatList
      chat,
      null, // threadInfo - will use topicId instead
      new TdApi.MessageTopicForum(topic.info.forumTopicId),
      highlightMessageId,
      highlightMode,
      null // filter
    );
    args.setForumTopic(topic);
    controller.setArguments(args);
    navigatedFromSearch = true; // Mark that we're navigating from search results
    navigateTo(controller);
  }

  private void showTopicOptions (TdApi.ForumTopic topic) {
    ForumTopicActions.show(this, topicList, topic, pinnedTopicCount() > 1 && isShowingAllTopics() ? this::beginPinnedReorder : null,
      deleted -> { }, isShowingAllTopics() && !inSearchMode() ? () -> toggleTopicSelection(topic) : null);
  }

  private void toggleTopicSelection (TdApi.ForumTopic topic) {
    int id = topic.info.forumTopicId;
    if (!isShowingAllTopics() || inSearchMode() || indexOfTopic(topics, id) < 0) return;
    if (!selectedTopics.add(id)) selectedTopics.remove(id);
    if (selectedTopics.isEmpty()) {
      closeSelectMode();
    } else if (inSelectMode()) {
      setSelectedCount(selectedTopics.size());
    } else {
      pinReorderEnabled = false;
      createTopicButton.setVisibility(View.GONE);
      openSelectMode(1);
    }
    updateVisibleSelection(true);
  }

  @Override
  public void onLeaveSelectMode () {
    selectedTopics.clear();
    updateVisibleSelection(true);
    createTopicButton.setVisibility(canCreateTopics() ? View.VISIBLE : View.GONE);
  }

  private void updateVisibleSelection (boolean animated) {
    for (int i = 0; i < recyclerView.getChildCount(); i++) {
      View view = recyclerView.getChildAt(i);
      if (view instanceof ChatView) {
        Object tag = view.getTag();
        ((ChatView) view).setIsSelected(tag instanceof TdApi.ForumTopic &&
          selectedTopics.contains(((TdApi.ForumTopic) tag).info.forumTopicId), animated);
      }
    }
  }

  private List<TdApi.ForumTopic> currentSelection (java.util.Set<Integer> ids) {
    List<TdApi.ForumTopic> selected = new ArrayList<>(ids.size());
    for (TdApi.ForumTopic topic : topicList.items()) {
      if (ids.contains(topic.info.forumTopicId)) selected.add(topic);
    }
    return selected.size() == ids.size() ? selected : Collections.emptyList();
  }

  private void showSelectedTopicActions () {
    java.util.Set<Integer> ids = new java.util.HashSet<>(selectedTopics);
    List<TdApi.ForumTopic> selected = currentSelection(ids);
    Options.Builder options = new Options.Builder();
    List<ForumTopicActions.Batch> actions = new ArrayList<>();
    for (ForumTopicActions.Batch action : ForumTopicActions.Batch.values()) {
      if (action.allowed(tdlib, chatId, selected)) {
        actions.add(action);
        options.item(new OptionItem(action.id, Lang.getString(action.title),
          action == ForumTopicActions.Batch.DELETE ? OptionColor.RED : OptionColor.NORMAL, action.icon));
      }
    }
    if (actions.isEmpty()) return;
    showOptions(options.build(), (view, id) -> {
      for (ForumTopicActions.Batch action : actions) {
        if (id != action.id) continue;
        Runnable apply = () -> {
          if (isDestroyed() || !selectedTopics.equals(ids)) return;
          List<TdApi.ForumTopic> latest = currentSelection(ids);
          if (!action.allowed(tdlib, chatId, latest)) return;
          closeSelectMode();
          action.send(this, topicList, chatId, latest);
        };
        if (action == ForumTopicActions.Batch.DELETE) {
          showConfirm(Lang.getString(R.string.vg_DeleteForumTopicsConfirm), Lang.getString(R.string.Delete),
            action.icon, OptionColor.RED, apply);
        } else {
          apply.run();
        }
        return true;
      }
      return false;
    });
  }

  private void showTopicFilterOptions () {
    // Use all topics from allTopics list
    if (allTopics == null || allTopics.isEmpty()) {
      return; // No topics to filter by
    }

    List<TdApi.ForumTopic> availableTopics = allTopics;

    // Track current selections - start with all topics if no filter, or current filter
    final java.util.Set<Long> currentSelections = new java.util.HashSet<>();
    if (selectedFilterTopicIds.isEmpty()) {
      // No filter = all topics selected
      for (TdApi.ForumTopic topic : availableTopics) {
        long topicId = topic.info.forumTopicId;
        currentSelections.add(topicId);
      }
    } else {
      currentSelections.addAll(selectedFilterTopicIds);
    }

    // Build checkbox items for multi-select
    List<ListItem> items = new ArrayList<>(availableTopics.size() + 2);
    items.add(new ListItem(ListItem.TYPE_PADDING).setHeight(Screen.dp(12f)).setBoolValue(true));

    // Add each topic as a checkbox option with topic icon
    for (TdApi.ForumTopic topic : availableTopics) {
      long topicId = topic.info.forumTopicId;
      boolean isSelected = currentSelections.contains(topicId);
      // Use TopicIconModifier to draw the actual topic icon (colored circle or custom emoji)
      TopicIconModifier iconModifier = new TopicIconModifier(tdlib, topic.info);
      // Icon is drawn on the left by the modifier, add padding for icon space
      String displayName = "        " + topic.info.name;
      items.add(new ListItem(
        ListItem.TYPE_CHECKBOX_OPTION,
        (int) topicId, // id
        0, // icon
        displayName, // string with space prefix for icon
        (int) topicId, // checkId (same as id for multi-select)
        isSelected
      ).setLongValue(topicId).setDrawModifier(iconModifier));
    }

    items.add(new ListItem(ListItem.TYPE_PADDING).setHeight(Screen.dp(12f)).setBoolValue(true));

    final int totalTopicCount = availableTopics.size();

    SettingsWrapBuilder b = new SettingsWrapBuilder(R.id.btn_filterTopic)
      .addHeaderItem(Lang.getString(R.string.FilterByTopic))
      .setRawItems(items)
      .setSaveStr(Lang.getString(R.string.Done))
      .setSettingProcessor((item, view, isUpdate) -> {
        // Apply the DrawModifier to render topic icons
        view.setDrawModifier(item.getDrawModifier());
      })
      .setOnSettingItemClick((view, settingsId, item, doneButton, settingsAdapter, window) -> {
        // Update our tracked selections when checkbox is toggled
        if (item.getViewType() == ListItem.TYPE_CHECKBOX_OPTION) {
          long topicId = item.getLongValue();
          if (currentSelections.contains(topicId)) {
            currentSelections.remove(topicId);
          } else {
            currentSelections.add(topicId);
          }
        }
      })
      .setIntDelegate((id, result) -> {
        // Use our tracked selections instead of the result array
        if (currentSelections.size() == totalTopicCount) {
          // All selected = no filter
          applyTopicFilter(new java.util.HashSet<>());
        } else {
          applyTopicFilter(new java.util.HashSet<>(currentSelections));
        }
      });

    showSettings(b);
  }

  private void applyTopicFilter (java.util.Set<Long> topicIds) {
    applyTopicFilter(topicIds, false);
  }

  private void applyTopicFilter (java.util.Set<Long> topicIds, boolean isAutoRetry) {
    selectedFilterTopicIds = topicIds;

    // Reset retry counter on manual filter change
    if (!isAutoRetry) {
      filterAutoRetryCount = 0;
    }

    // Update FAB appearance based on filter state
    if (filterTopicButton != null) {
      if (!topicIds.isEmpty()) {
        // Filter is active - use accent color
        filterTopicButton.init(R.drawable.baseline_tune_24, 56f, 4f, ColorId.circleButtonActive, ColorId.circleButtonActiveIcon);
      } else {
        // No filter - regular color
        filterTopicButton.init(R.drawable.baseline_tune_24, 56f, 4f, ColorId.circleButtonRegular, ColorId.circleButtonRegularIcon);
      }
    }

    if (topicIds.isEmpty()) {
      // Show all results
      messageSearchResults.clear();
      messageSearchResults.addAll(unfilteredMessageResults);
    } else {
      // Filter to only show messages from selected topics
      messageSearchResults.clear();
      for (TopicMessageSearchResult result : unfilteredMessageResults) {
        long topicId = result.topic.info.forumTopicId; // Cast int to long for Set<Long> contains check
        if (topicIds.contains(topicId)) {
          messageSearchResults.add(result);
        }
      }
    }

    // Auto-retry: if filtered results are empty but more messages available, load more
    if (messageSearchResults.isEmpty() && !topicIds.isEmpty() && canLoadMoreMessages && filterAutoRetryCount < MAX_AUTO_RETRY) {
      filterAutoRetryCount++;
      pendingFilterTopicIds = new java.util.HashSet<>(topicIds);

      // Show "searching deeper" message
      emptyView.setVisibility(View.VISIBLE);
      emptyView.showInfo(Lang.getString(R.string.LoadingTopics) + "...");

      // Load more pages
      loadMoreMessages();
      return;
    }

    // Clear pending filter
    pendingFilterTopicIds = null;

    adapter.setMessageSearchResults(messageSearchResults, currentSearchQuery);
    updateTopicSearchRows();
  }

  private void showCreateTopicDialog () {
    ForumTopicActions.create(this, chat, info -> {
      topicList.requestTopic(info.forumTopicId);
      ForumTopicActions.openCreatedTopic(this, chat, info);
    });
  }

  private boolean canCreateTopics () {
    return ForumTopicActions.canCreate(tdlib, chat);
  }

  private boolean canManageTopics () {
    return ForumTopicPermissions.canManage(isBotForum, tdlib.canManageBotForumTopics(chatId), tdlib.chatStatus(chatId));
  }

  // ---- Pinned topic drag-reorder (#845) ----

  void beginPinnedReorder () {
    if (!isDestroyed() && isShowingAllTopics() && canManageTopics() && pinnedTopicCount() > 1) {
      pinReorderEnabled = true;
      UI.showToast(R.string.HoldAndDragToReorder, Toast.LENGTH_SHORT);
    }
  }

  // Pinned topics form a contiguous prefix of `topics`.
  private int pinnedTopicCount () {
    if (topics == null) return 0;
    int count = 0;
    for (TdApi.ForumTopic topic : topics) {
      if (topic.isPinned) {
        count++;
      } else {
        break;
      }
    }
    return count;
  }

  // True when the topic at `position` is a pinned topic the admin may reorder.
  private boolean canReorderPinnedTopicAt (int position) {
    if (!pinReorderEnabled || !canManageTopics() || !isShowingAllTopics()) {
      return false;
    }
    int pinnedCount = pinnedTopicCount();
    // Need at least two pinned topics for reordering to make sense.
    return pinnedCount > 1 && position >= 0 && position < pinnedCount;
  }

  // Collects the current visual order of pinned topic ids and pushes it to TDLib.
  private void sendPinnedTopicsOrder () {
    int pinnedCount = pinnedTopicCount();
    if (pinnedCount == 0) return;
    int[] orderedTopicIds = new int[pinnedCount];
    for (int i = 0; i < pinnedCount; i++) {
      orderedTopicIds[i] = topics.get(i).info.forumTopicId;
    }
    topicList.setPinnedOrder(orderedTopicIds);
    tdlib.client().send(new TdApi.SetPinnedForumTopics(chatId, orderedTopicIds), result -> {
      if (result.getConstructor() == TdApi.Error.CONSTRUCTOR) {
        UI.post(() -> {
          if (isDestroyed()) return;
          UI.showError(result);
          topicList.refresh();
        });
      }
    });
  }

  // Reorders visible rows while dragging; the shared order changes only on drop.
  private boolean movePinnedTopic (int fromPosition, int toPosition) {
    int pinnedCount = pinnedTopicCount();
    if (fromPosition < 0 || toPosition < 0 ||
        fromPosition >= pinnedCount || toPosition >= pinnedCount ||
        fromPosition == toPosition) {
      return false;
    }
    TdApi.ForumTopic moved = topics.remove(fromPosition);
    topics.add(toPosition, moved);
    return true;
  }

  private static int indexOfTopic (List<TdApi.ForumTopic> list, int forumTopicId) {
    for (int i = 0; i < list.size(); i++) {
      if (list.get(i).info.forumTopicId == forumTopicId) {
        return i;
      }
    }
    return -1;
  }

  private class PinReorderCallback extends ItemTouchHelper.Callback {
    private final Paint swipeText = new Paint(Paint.ANTI_ALIAS_FLAG);

    PinReorderCallback () { swipeText.setTextSize(Screen.dp(14)); }

    private int dragFrom = -1;
    private int dragTo = -1;

    @Override
    public boolean isLongPressDragEnabled () {
      // A normal long press opens actions, including on pinned entries.
      return pinReorderEnabled;
    }

    @Override
    public boolean isItemViewSwipeEnabled () {
      return !pinReorderEnabled && selectedTopics.isEmpty() && !inSearchMode() && !isBotForum && isShowingAllTopics();
    }

    private boolean canSwipeGeneral (Object tag) {
      return tag instanceof TdApi.ForumTopic && ForumTopicPermissions.canHideGeneral(isBotForum,
        tdlib.chatStatus(chatId), ((TdApi.ForumTopic) tag).info);
    }

    @Override
    public int getMovementFlags (@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder) {
      if (isItemViewSwipeEnabled() && canSwipeGeneral(viewHolder.itemView.getTag())) {
        return makeMovementFlags(0, Lang.rtl() ? ItemTouchHelper.RIGHT : ItemTouchHelper.LEFT);
      }
      if (!canReorderPinnedTopicAt(viewHolder.getBindingAdapterPosition())) return 0;
      return makeMovementFlags(ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0);
    }

    @Override
    public boolean canDropOver (@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder current, @NonNull RecyclerView.ViewHolder target) {
      // Confine drops to the pinned section.
      int pinnedCount = pinnedTopicCount();
      int targetPosition = target.getBindingAdapterPosition();
      return targetPosition >= 0 && targetPosition < pinnedCount;
    }

    @Override
    public boolean onMove (@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder, @NonNull RecyclerView.ViewHolder target) {
      int fromPosition = viewHolder.getBindingAdapterPosition();
      int toPosition = target.getBindingAdapterPosition();
      if (movePinnedTopic(fromPosition, toPosition)) {
        reorderingPins = true;
        if (dragFrom == -1) {
          dragFrom = fromPosition;
        }
        dragTo = toPosition;
        adapter.notifyItemMoved(fromPosition, toPosition);
        return true;
      }
      return false;
    }

    @Override
    public void onSwiped (@NonNull RecyclerView.ViewHolder viewHolder, int direction) {
      int index = viewHolder.getBindingAdapterPosition();
      if (index < 0 || index >= topics.size()) return;
      TdApi.ForumTopic topic = topics.get(index);
      adapter.notifyItemChanged(index);
      if (viewHolder.itemView.getTag() == topic && isItemViewSwipeEnabled() && canSwipeGeneral(topic)) {
        ForumTopicActions.toggleGeneral(ForumTopicsController.this, topicList, topic.info);
      }
    }

    @Override
    public void onChildDraw (@NonNull Canvas canvas, @NonNull RecyclerView list, @NonNull RecyclerView.ViewHolder holder,
                             float dx, float dy, int state, boolean isActive) {
      Object tag = holder.itemView.getTag();
      if (state == ItemTouchHelper.ACTION_STATE_SWIPE && dx != 0 && tag instanceof TdApi.ForumTopic) {
        View row = holder.itemView;
        boolean right = dx > 0;
        float left = right ? row.getLeft() : row.getRight() + dx;
        float end = right ? row.getLeft() + dx : row.getRight();
        canvas.save();
        canvas.clipRect(left, row.getTop(), end, row.getBottom());
        canvas.drawColor(Theme.getColor(ColorId.filling));
        swipeText.setColor(Theme.getColor(ColorId.textNeutral));
        swipeText.setTextAlign(right ? Paint.Align.LEFT : Paint.Align.RIGHT);
        TdApi.ForumTopicInfo info = ((TdApi.ForumTopic) tag).info;
        canvas.drawText(Lang.getString(info.isHidden ? R.string.vg_ShowGeneralTopic : R.string.vg_HideGeneralTopic),
          right ? left + Screen.dp(16) : end - Screen.dp(16),
          (row.getTop() + row.getBottom() - swipeText.ascent() - swipeText.descent()) / 2, swipeText);
        canvas.restore();
      }
      super.onChildDraw(canvas, list, holder, dx, dy, state, isActive);
    }

    @Override
    public void clearView (@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder) {
      super.clearView(recyclerView, viewHolder);
      reorderingPins = false;
      if (!isDestroyed() && dragFrom != -1 && dragTo != -1) {
        if (dragFrom != dragTo && canManageTopics() && isShowingAllTopics()) {
          sendPinnedTopicsOrder();
        } else {
          onTopicListChanged();
        }
      }
      dragFrom = dragTo = -1;
    }
  }

  // TdlibCache.SupergroupDataChangeListener implementation
  @Override
  public void onSupergroupUpdated (TdApi.Supergroup supergroup) {
    tdlib.ui().post(() -> {
      if (ChatId.toSupergroupId(chatId) == supergroup.id && !isDestroyed()) {
        // Reopen the chat only when forum mode is turned off, not on any supergroup update.
        // The layout set by the admins (hasForumTabs) is ignored: the user chooses it here.
        final boolean wasForum = knownIsForum;
        knownIsForum = supergroup.isForum;
        if (wasForum && !supergroup.isForum && chat != null) {
          if (isFocused()) openWithoutTopics();
          else addOneShotFocusListener(() -> tdlib.ui().post(this::openWithoutTopics));
        }
      }
    });
  }

  private void openWithoutTopics () {
    if (isDestroyed() || !isFocused() || knownIsForum || navigationController() == null ||
        navigationController().getCurrentStackItem() != this) return;
    MessagesController messages = new MessagesController(context, tdlib);
    messages.setArguments(new MessagesController.Arguments(null, chat, null, null, null, 0, null));
    ChatTopicTabs.replace(this, messages);
  }

  @Override
  public void onSupergroupFullUpdated (long supergroupId, TdApi.SupergroupFullInfo newSupergroupFull) {
    // Not used
  }

  // Message search result data class
  public static class TopicMessageSearchResult {
    public final TdApi.ForumTopic topic;
    public final TdApi.Message foundMessage;
    public final String highlightQuery;

    public TopicMessageSearchResult (TdApi.ForumTopic topic, TdApi.Message foundMessage, String query) {
      this.topic = topic;
      this.foundMessage = foundMessage;
      this.highlightQuery = query;
    }
  }

  // Inner adapter class
  private static class ForumTopicsAdapter extends RecyclerView.Adapter<ForumTopicViewHolder> {
    private final ForumTopicsController controller;
    private List<TdApi.ForumTopic> topics = new ArrayList<>();
    private List<TopicMessageSearchResult> messageSearchResults = new ArrayList<>();
    private List<TdApi.ForumTopic> titleMatches = Collections.emptyList();
    private boolean isMessageSearchMode = false;
    private String highlightQuery;

    ForumTopicsAdapter (ForumTopicsController controller) {
      this.controller = controller;
    }

    void setTopics (List<TdApi.ForumTopic> topics, @Nullable String highlightQuery) {
      this.topics = topics;
      this.highlightQuery = highlightQuery;
      this.isMessageSearchMode = false;
      titleMatches = Collections.emptyList();
      notifyDataSetChanged();
    }

    void setTitleMatches (List<TdApi.ForumTopic> matches) {
      if (!titleMatches.equals(matches)) {
        titleMatches = matches;
        notifyDataSetChanged();
      }
    }

    void setMessageSearchResults (List<TopicMessageSearchResult> results, @Nullable String highlightQuery) {
      this.messageSearchResults = results != null ? results : new ArrayList<>();
      this.highlightQuery = highlightQuery;
      this.isMessageSearchMode = true;
      notifyDataSetChanged();
    }

    @NonNull
    @Override
    public ForumTopicViewHolder onCreateViewHolder (@NonNull ViewGroup parent, int viewType) {
      ChatView view = new ChatView(parent.getContext(), controller.tdlib);
      view.setOnClickListener(controller);
      if (!controller.pickerMode()) view.setOnLongClickListener(controller);
      controller.addThemeInvalidateListener(view);
      return new ForumTopicViewHolder(view);
    }

    @Override
    public void onBindViewHolder (@NonNull ForumTopicViewHolder holder, int position) {
      if (isMessageSearchMode && position >= titleMatches.size()) {
        TopicMessageSearchResult result = messageSearchResults.get(position - titleMatches.size());
        holder.bind(controller, result.topic, result.foundMessage, result.highlightQuery, result);
      } else {
        TdApi.ForumTopic topic = isMessageSearchMode && position < titleMatches.size() ? titleMatches.get(position) : topics.get(position);
        holder.bind(controller, topic, null, highlightQuery, topic);
      }
    }

    @Override
    public void onViewAttachedToWindow (@NonNull ForumTopicViewHolder holder) {
      ((ChatView) holder.itemView).attach();
    }

    @Override
    public void onViewDetachedFromWindow (@NonNull ForumTopicViewHolder holder) {
      ((ChatView) holder.itemView).detach();
    }

    @Override
    public void onViewRecycled (@NonNull ForumTopicViewHolder holder) {
      ForumTopicViewHolder.unbind((ChatView) holder.itemView);
    }

    @Override
    public int getItemCount () {
      return isMessageSearchMode ? titleMatches.size() + messageSearchResults.size() : topics.size();
    }
  }

  /** A topic row is the stock chat row ({@link TGChat#newForumTopic}), rebuilt on each bind: topic changes rebind it. */
  private static class ForumTopicViewHolder extends RecyclerView.ViewHolder {
    ForumTopicViewHolder (@NonNull View itemView) {
      super(itemView);
    }

    void bind (ForumTopicsController controller, TdApi.ForumTopic topic, @Nullable TdApi.Message foundMessage, @Nullable String highlightQuery, Object tag) {
      ChatView view = (ChatView) itemView;
      TdApi.Chat chat = controller.tdlib.chat(controller.chatId);
      if (chat == null) {
        chat = controller.chat;
      }
      TGChat oldRow = view.getChat();
      view.setTag(tag);
      view.setIsSelected(controller.selectedTopics.contains(topic.info.forumTopicId), false);
      view.setChat(chat != null ? TGChat.newForumTopic(controller, chat, topic, foundMessage, highlightQuery) : null);
      if (controller.pickerMode()) {
        boolean enabled = controller.canPickTopic(topic.info);
        view.setEnabled(enabled);
        view.setAlpha(enabled ? 1f : 0.56f);
        view.setContentDescription(topic.info.name);
      }
      // The row stands for a topic: no preview of the whole chat on hold
      view.setPreviewChatId(null, 0, null);
      if (oldRow != null) {
        oldRow.performDestroy();
      }
    }

    static void unbind (ChatView view) {
      TGChat row = view.getChat();
      if (row != null) {
        view.setChat(null);
        row.performDestroy();
      }
    }
  }
}
