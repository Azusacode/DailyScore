/*
 * planner-core.js — 从「周时间安排表」网页抽出的排程核心（与网页逻辑一致）
 * 来源：网页周计划（备份数据格式）
 * 改动只有两处：① "今天" 由参数传入，不读系统时间；② 状态通过参数传入，不读全局变量。
 * 运行环境：JavaScriptCore（iOS / macOS），无 DOM。
 *
 * 入口：DSPlanner.dayPlan(snapshotJSON, tracksJSON, todayKey, targetKey, optionsJSON) -> JSON 字符串
 *   snapshotJSON: 网页「备份数据」格式
 *   tracksJSON:   tracks.json（考试A / 考试B / 英语计划）
 *   todayKey:     "yyyy-MM-dd"，排程基准日（通常就是今天）
 *   targetKey:    "yyyy-MM-dd"，要取哪一天的计划
 *   optionsJSON:  {"reviewDays":3}
 */
var DSPlanner = (function () {
  "use strict";

  var KIND_ORDER = ["exam", "important", "holiday", "class", "work", "garbage", "other"];

  /* ---------- 日期工具（与网页相同） ---------- */
  function midnight(date) { return new Date(date.getFullYear(), date.getMonth(), date.getDate()); }
  function addDays(date, amount) { var next = midnight(date); next.setDate(next.getDate() + amount); return next; }
  function startOfWeek(date) {
    var base = midnight(date); var day = base.getDay();
    base.setDate(base.getDate() + (day === 0 ? -6 : 1 - day)); return base;
  }
  function pad2(n) { return String(n).length < 2 ? "0" + n : String(n); }
  function ymd(date) { return date.getFullYear() + "-" + pad2(date.getMonth() + 1) + "-" + pad2(date.getDate()); }
  function parseKey(key) {
    var match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(String(key));
    if (!match) return null;
    var year = Number(match[1]), month = Number(match[2]), day = Number(match[3]);
    var date = new Date(year, month - 1, day);
    if (date.getFullYear() !== year || date.getMonth() !== month - 1 || date.getDate() !== day) return null;
    return date;
  }
  function minutesBetween(start, end) {
    var a = start.split(":").map(Number), b = end.split(":").map(Number);
    return (b[0] * 60 + b[1]) - (a[0] * 60 + a[1]);
  }
  function addMinutes(time, amount) {
    var parts = time.split(":").map(Number);
    var total = Math.min(parts[0] * 60 + parts[1] + amount, 23 * 60 + 59);
    return pad2(Math.floor(total / 60)) + ":" + pad2(total % 60);
  }
  function cleanTitle(title) { return title.replace(/^【[^】]*】/, "").replace(/\s+[A-Z]\d+$/, ""); }

  function create(state, tracksData, options) {
    var settings = { reviewDays: options && typeof options.reviewDays === "number" ? options.reviewDays : 3 };
    var TRACKS = tracksData.tracks;
    var IELTS_WORDS = tracksData.ielts.words;
    var IELTS_DAILY = tracksData.ielts.daily;
    var examIndex = null;
    var taskCache = null;

    state.events = state.events || [];
    state.rules = (state.rules || []).map(function (rule) {
      if (!Array.isArray(rule.skip)) rule.skip = [];
      if (!Array.isArray(rule.days)) rule.days = [];
      return rule;
    });
    state.weeks = state.weeks || {};
    state.taskDone = state.taskDone || {};
    state.customTasks = state.customTasks || [];
    state.trackWeight = state.trackWeight || {};

    /* ---------- 事件与规则（网页 eventsOn / classesOn） ---------- */
    function ruleHits(rule, date) {
      var key = ymd(date);
      if (rule.from && key < rule.from) return false;
      if (rule.until && key > rule.until) return false;
      if (rule.skip.indexOf(key) !== -1) return false;
      var day = (date.getDay() + 6) % 7;
      if (rule.freq === "nth") return day === rule.weekday && Math.ceil(date.getDate() / 7) === rule.n;
      return rule.days.indexOf(day) !== -1;
    }

    function compareItems(a, b) {
      var rank = KIND_ORDER.indexOf(a.kind) - KIND_ORDER.indexOf(b.kind);
      if (rank) return rank;
      return (a.time || "") < (b.time || "") ? -1 : (a.time || "") > (b.time || "") ? 1 : 0;
    }

    function examShortName(title) {
      return cleanTitle(title.replace(/\n+/g, " "))
        .replace(/（.*$/, "")
        .replace(/\s*(理解度テスト.*|理解度確認.*|確認.*|テスト.*|前半.*|後半.*|Final.*|国家試験|公開テスト|A-Cレベル.*|考试)$/, "")
        .trim();
    }

    function buildExamIndex() {
      var exams = [];
      Object.keys(state.weeks).forEach(function (weekKey) {
        var week = state.weeks[weekKey];
        if (week._auto) return;
        var monday = parseKey(weekKey);
        (week.rows || []).forEach(function (row) {
          row.cells.forEach(function (text, day) {
            if (row.tags[day] === "red" && String(text).indexOf("考试") !== -1) {
              exams.push({ date: addDays(monday, day), time: row.start, name: examShortName(text) });
            }
          });
        });
      });
      state.events.forEach(function (event) {
        if (event.kind === "exam" && event.title.indexOf("準備") === -1) {
          exams.push({ date: parseKey(event.date), time: event.time, name: examShortName(event.title) });
        }
      });
      var index = {};
      var days = settings.reviewDays;
      exams.forEach(function (exam) {
        if (!exam.name || !exam.date) return;
        for (var back = 0; back <= days && days > 0; back++) {
          var key = ymd(addDays(exam.date, -back));
          if (!index[key]) index[key] = [];
          index[key].push({ name: exam.name, at: ymd(exam.date), sameDay: back === 0, time: exam.time });
        }
      });
      return index;
    }

    function reviewSubjects(key, time) {
      if (!examIndex) examIndex = buildExamIndex();
      var list = (examIndex[key] || []).filter(function (entry) {
        return !entry.sameDay || (entry.time && time && time < entry.time);
      }).sort(function (a, b) { return a.at < b.at ? -1 : a.at > b.at ? 1 : 0; });
      var names = [];
      list.forEach(function (entry) { if (names.indexOf(entry.name) === -1) names.push(entry.name); });
      return names.join(" / ");
    }

    function eventsOn(date) {
      var key = ymd(date);
      var list = [];
      state.events.forEach(function (event) {
        if (event.date <= key && key <= (event.end || event.date)) list.push({ kind: event.kind, title: event.title, time: event.time, endTime: event.endTime, eventId: event.id, key: "e:" + event.id, start: event.date });
      });
      state.rules.forEach(function (rule) {
        if (!ruleHits(rule, date)) return;
        var item = { kind: rule.kind, title: rule.title, time: rule.time, endTime: rule.endTime, ruleId: rule.id, study: !!rule.study, key: "r:" + rule.id + ":" + key };
        var review = rule.study ? reviewSubjects(key, rule.time) : "";
        if (review) {
          item.original = rule.title;
          item.review = true;
          var place = rule.title.indexOf("图书馆") === 0 ? "图书馆" : rule.title.indexOf("家") !== -1 ? "家 / 咖啡馆" : "";
          item.title = "考前复习：" + review + (place ? "（" + place + "）" : "");
        }
        list.push(item);
      });
      return list.sort(compareItems);
    }

    function classesOn(date) {
      var week = state.weeks[ymd(startOfWeek(date))];
      if (!week) return [];
      var day = (date.getDay() + 6) % 7;
      var list = [];
      (week.rows || []).forEach(function (row) {
        if (String(row.cells[day]).trim() === "") return;
        list.push({ kind: "class", title: row.cells[day].trim().replace(/\n+/g, " "), time: row.start, endTime: row.end, tag: row.tags[day], key: "c:" + ymd(startOfWeek(date)) + ":" + row.id + ":" + day });
      });
      return list;
    }

    /* ---------- 任务与排程（网页 allTasks / getPlan） ---------- */
    function ieltsStart() {
      return state.ielts && parseKey(state.ielts.start) ? state.ielts.start : "2026-11-15";
    }

    function ieltsPractice(n) {
      var words = n * IELTS_DAILY;
      var reading = n % 2 === 1;
      if (words <= 600) {
        return reading ? "英语阅读①：读 1 篇 A2 短文，做 3 小题，在原文圈出依据，再写 2 句概括"
          : "英语听力①：听 1 段日常对话，记下 2 个细节，口头答 1 个相关问题";
      }
      if (words <= 1400) {
        if (!reading) return "英语听力②：用英语哥、小站或随书音频做 3～5 题，重听 1 个漏掉的句子";
        return Math.ceil(n / 2) % 2 === 1 ? "英语阅读②：读 1 篇分级短文；选 1 题，找出题目和原文怎样换了说法"
          : "英语阅读②：《剑桥英语》阅读第一篇做 3～5 题；选 1 题，找出题目和原文怎样换了说法";
      }
      if (words <= 2200) {
        return reading ? "英语阅读③：同一题型做 5～7 题（一篇可分几次完成）；每完成一篇写 1 个作文段落"
          : "英语听力③：做 1 个完整听力部分（10 题），再挑 1 张口语话题卡讲一件具体的事";
      }
      return reading ? "英语阅读④：集中练最常错的题型；本阶段独立完成并修改小作文、大作文各 1 篇"
        : "英语听力④：复听错题，练口语追问；阶段末用没做过的题测一次四项";
    }

    function allTasks() {
      if (taskCache) return taskCache;
      var list = [];
      // App 版：学习线列表（tracks.json 的 tracks）里没有的线不排，用来按需关掉某条线
      var hasTrack = function (id) { return !!trackOf(id); };
      if (hasTrack("jt")) tracksData.jtPlan.forEach(function (row, i) {
        if (row.est) list.push({ id: "jt:" + (i + 1), track: "jt", title: "考试A｜" + row.title, est: row.est, due: row.due });
      });
      if (hasTrack("dk")) tracksData.dkPlan.forEach(function (row, i) {
        list.push({ id: "dk:" + (i + 1), track: "dk", title: "考试B " + row.subject + "｜" + row.source + "：" + row.title, est: row.est, due: row.due });
      });
      var start = parseKey(ieltsStart());
      var days = Math.ceil(IELTS_WORDS / IELTS_DAILY);
      for (var n = 1; n <= days; n++) {
        var due = ymd(addDays(start, n - 1));
        if (hasTrack("iw")) list.push({ id: "iw:" + n, track: "iw", title: "英语单词 第 " + n + " 天：背到第 " + Math.min(IELTS_WORDS, n * IELTS_DAILY) + " 词", est: 20, due: due, anytime: true });
        if (hasTrack("ip")) list.push({ id: "ip:" + n, track: "ip", title: ieltsPractice(n), est: n * IELTS_DAILY > 1400 ? 40 : 30, due: due });
      }
      state.customTasks.forEach(function (task) {
        if (task.goal) return;
        list.push({ id: task.id, track: "my", title: task.title, est: task.est, due: task.due, weight: task.weight, free: true, start: task.start || "" });
      });
      taskCache = list;
      return list;
    }

    function trackOf(id) {
      for (var i = 0; i < TRACKS.length; i++) if (TRACKS[i].id === id) return TRACKS[i];
      return null;
    }
    function weightOf(task) {
      if (task.weight) return task.weight;
      return state.trackWeight[task.track] || (trackOf(task.track) || { weight: 3 }).weight;
    }
    function dayGap(fromDate, toKey) { return Math.round((parseKey(toKey) - fromDate) / 86400000); }
    function priorityOf(task, date) {
      var left = Math.max(-1, dayGap(date, task.due));
      return weightOf(task) * (1 + 14 / (left + 2));
    }

    function studySlots(date, ruleMap) {
      var slots = [];
      var any = false;
      var exam = false;
      eventsOn(date).forEach(function (item) {
        if (item.kind === "exam" && item.title.indexOf("準備") === -1) exam = true;
        if (!item.ruleId || !item.time || !item.endTime) return;
        var rule = ruleMap[item.ruleId];
        if (!rule || !rule.study) return;
        any = true;
        var left = minutesBetween(item.time, item.endTime);
        if (left > 0) slots.push({ cursor: item.time, left: left, review: item.review ? item.title : "" });
      });
      if (!any && !exam) slots.push({ cursor: "10:00", left: 120 });
      return slots.sort(function (a, b) { return a.cursor < b.cursor ? -1 : 1; });
    }

    function slotFits(slot, task) {
      if (slot.left < task.est) return false;
      if (!slot.review || task.free) return true;
      var tag = task.track === "jt" ? "考试A" : task.track === "dk" ? "考试B" : "";
      return !!tag && slot.review.indexOf(tag) !== -1;
    }

    function getPlan(todayKey) {
      var today = parseKey(todayKey);
      var tasks = allTasks();
      var plan = { byDate: {}, when: {}, last: {}, map: {} };
      var queues = {};
      var doneToday = [];
      var remaining = 0;
      var ruleMap = {};
      state.rules.forEach(function (rule) { ruleMap[rule.id] = rule; });

      function put(key, task, time, done) {
        var item = {
          kind: "task", taskId: task.id, key: "t:" + task.id, title: task.title, track: task.track, done: done,
          time: time, endTime: time ? addMinutes(time, task.est) : "", est: task.est, due: task.due,
          weight: weightOf(task), score: Math.round(priorityOf(task, parseKey(key)) * 10) / 10,
          late: !done && task.due < key ? -dayGap(parseKey(key), task.due) : 0, anytime: !!task.anytime
        };
        (plan.byDate[key] = plan.byDate[key] || []).push(item);
        plan.when[task.id] = key;
        if (!done && (!plan.last[task.track] || key > plan.last[task.track])) plan.last[task.track] = key;
      }

      function takeSlot(slots, task) {
        for (var i = 0; i < slots.length; i++) {
          if (slotFits(slots[i], task)) {
            var time = slots[i].cursor;
            slots[i].cursor = addMinutes(time, task.est);
            slots[i].left -= task.est;
            return time;
          }
        }
        return null;
      }

      tasks.forEach(function (task) {
        plan.map[task.id] = task;
        var doneOn = state.taskDone[task.id];
        if (doneOn) {
          if (doneOn === todayKey) doneToday.push(task);
          else put(doneOn, task, "", true);
          return;
        }
        var queue = task.free ? "my:" + task.id : task.track;
        (queues[queue] = queues[queue] || []).push(task);
        remaining += 1;
      });
      var names = Object.keys(queues);

      for (var offset = 0; offset < 420 && remaining > 0; offset++) {
        var date = addDays(today, offset);
        var key = ymd(date);
        var slots = studySlots(date, ruleMap);
        var used = {};
        if (offset === 0) {
          doneToday.forEach(function (task) {
            put(key, task, task.anytime ? "" : (takeSlot(slots, task) || ""), true);
            used[task.track] = (used[task.track] || 0) + 1;
          });
        }
        names.forEach(function (name) {
          var head = queues[name][0];
          if (!head || !head.anytime || used[head.track] || head.due > key) return;
          put(key, head, "", false);
          used[head.track] = 1;
          queues[name].shift();
          remaining -= 1;
        });
        for (;;) {
          var best = null;
          var bestScore = -1;
          names.forEach(function (name) {
            var head = queues[name][0];
            if (!head || head.anytime) return;
            if (head.start && head.start > key) return;
            if (!head.free) {
              if (head.due > key) return;
              if ((used[head.track] || 0) >= 2) return;
            }
            if (!slots.some(function (slot) { return slotFits(slot, head); })) return;
            var score = priorityOf(head, date);
            if (score > bestScore) { bestScore = score; best = name; }
          });
          if (!best) break;
          var task = queues[best].shift();
          put(key, task, takeSlot(slots, task), false);
          used[task.track] = (used[task.track] || 0) + 1;
          remaining -= 1;
        }
      }
      Object.keys(plan.byDate).forEach(function (k) {
        plan.byDate[k].sort(function (a, b) { return (a.time || "") < (b.time || "") ? -1 : (a.time || "") > (b.time || "") ? 1 : 0; });
      });
      return plan;
    }

    /* ---------- 对外：某一天的全部项目 ---------- */
    function dayPlan(todayKey, targetKey) {
      var date = parseKey(targetKey);
      var events = eventsOn(date);
      var studyRules = events.filter(function (item) { return item.study && item.time && item.endTime; });
      var tasks = (getPlan(todayKey).byDate[targetKey] || []).map(function (item) {
        // 标出任务落在哪个自习时段（用于判断计划地点）
        if (item.time) {
          for (var i = 0; i < studyRules.length; i++) {
            var slot = studyRules[i];
            if (slot.time <= item.time && item.time < slot.endTime) { item.slotTitle = slot.original || slot.title; break; }
          }
        }
        return item;
      });
      return { date: targetKey, today: todayKey, classes: classesOn(date), events: events, tasks: tasks };
    }

    return { dayPlan: dayPlan, getPlan: getPlan };
  }

  return {
    dayPlan: function (snapshotJSON, tracksJSON, todayKey, targetKey, optionsJSON) {
      var planner = create(JSON.parse(snapshotJSON), JSON.parse(tracksJSON), optionsJSON ? JSON.parse(optionsJSON) : null);
      return JSON.stringify(planner.dayPlan(todayKey, targetKey));
    }
  };
})();
