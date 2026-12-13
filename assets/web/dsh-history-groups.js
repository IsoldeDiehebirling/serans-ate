// SPDX-FileCopyrightText: 2026 DSH Go contributors
// SPDX-License-Identifier: AGPL-3.0-only
// Adapted from DSH Go by ccch1mneyyy, commit 17a677a78713d7f3e1a3f82024466d369383e2e0.
// https://github.com/ccch1mneyyy/dsh-Go/blob/17a677a78713d7f3e1a3f82024466d369383e2e0/app/lib/state/drawer_view_state.dart#L464-L486
// https://github.com/ccch1mneyyy/dsh-Go/blob/17a677a78713d7f3e1a3f82024466d369383e2e0/app/lib/state/drawer_view_state.dart#L664-L727
// Modified 2026-12-03: translated calendar grouping, sorting and filtered blocks to JavaScript.
// The history store supplies filtered records and their timestamps.

(() => {
  "use strict";

  const dayLength = 86400000;
  const days = ["today", "yesterday", "week", "earlier"];

  function calendarDay(value) {
    if (value == null || value === "") return new Date(NaN);
    const local = new Date(value);
    const day = new Date(0);
    day.setUTCFullYear(local.getFullYear(), local.getMonth(), local.getDate());
    return day;
  }

  function bucket(timestamp, now = new Date()) {
    // Keep the local calendar fields on a fixed-length UTC axis across daylight-saving changes.
    const today = calendarDay(now);
    const day = calendarDay(timestamp);
    const difference = (today - day) / dayLength;
    if (difference <= 0) return "today";
    if (difference === 1) return "yesterday";
    const sinceMonday = (today.getUTCDay() + 6) % 7;
    const monday = today.getTime() - sinceMonday * dayLength;
    return day >= monday ? "week" : "earlier";
  }

  function blocks(records, { groupByDay = true, sort = "activity", now = new Date() } = {}) {
    const sorted = records.map(record => {
      const value = sort === "created" ? record.createdAt ?? record.updatedAt : record.updatedAt ?? record.createdAt;
      const time = new Date(value).getTime();
      return { record, time: Number.isFinite(time) ? time : -Infinity };
    }).sort((a, b) => {
      const byTime = b.time - a.time;
      if (byTime) return byTime;
      const leftId = String(a.record.id);
      const rightId = String(b.record.id);
      return leftId < rightId ? -1 : Number(leftId > rightId);
    });

    if (!groupByDay) return [{ bucket: null, items: sorted.map(entry => entry.record) }];

    const groups = new Map();
    for (const { record, time } of sorted) {
      const day = bucket(time, now);
      if (!groups.has(day)) groups.set(day, []);
      groups.get(day).push(record);
    }
    return days.filter(day => groups.has(day)).map(day => ({ bucket: day, items: groups.get(day) }));
  }

  window.SeransHistoryGroups = Object.freeze({ bucket, blocks });
})();
