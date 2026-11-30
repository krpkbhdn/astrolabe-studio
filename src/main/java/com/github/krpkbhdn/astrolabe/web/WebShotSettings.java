package com.github.krpkbhdn.astrolabe.web;

import java.time.Duration;

/** How eagerly taken mark screenshots are sized and when the UI warns about their number. */
public record WebShotSettings(int shortSide, int longSide, int warnCount, Duration frameWait) {
}
