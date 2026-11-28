import { Injectable, signal } from '@angular/core';
import { Capacitor, registerPlugin } from '@capacitor/core';
import { LocalNotifications } from '@capacitor/local-notifications';
import { Haptics, ImpactStyle, NotificationType } from '@capacitor/haptics';
import { Geolocation } from '@capacitor/geolocation';

export interface WaqtNativeConfig {
  latitude: number;
  longitude: number;
  city: string;
  methodId: number;
  school: number;
  timezoneId: string;
  isBn: boolean;
  enabled: boolean;
  autoPlayAdhan: boolean;
  defaultMuted: boolean;
  volume: number;
  fajr: boolean;
  sunrise: boolean;
  dhuhr: boolean;
  asr: boolean;
  maghrib: boolean;
  isha: boolean;
}

export interface WaqtNativeAlarmPayload {
  id: number;
  name: string;
  time: number;
  title: string;
  body: string;
}

export interface WaqtNativeDayPayload {
  date: string;
  alarms: WaqtNativeAlarmPayload[];
}

export interface ScheduledAlarmsInfo {
  count: number;
  nextTriggerAtMillis: number;
  nextWaqtName: string;
  alarmClockArmed: boolean;
}

export interface AndroidAlarmHelperPlugin {
  isBatteryOptimizationIgnored(): Promise<{ isIgnored: boolean }>;
  requestIgnoreBatteryOptimization(): Promise<{ requested: boolean }>;
  openBatteryOptimizationSettings(): Promise<void>;
  openExactAlarmSettings(): Promise<void>;
  openAppSettings(): Promise<void>;
  openAutoStartSettings(): Promise<{ opened: boolean }>;
  isExactAlarmGranted(): Promise<{ isGranted: boolean }>;
  isAutoRevokeWhitelisted(): Promise<{ isWhitelisted: boolean }>;
  openUnusedAppSettings(): Promise<void>;
  canUseFullScreenIntent(): Promise<{ isGranted: boolean }>;
  openFullScreenIntentSettings(): Promise<void>;
  getScheduledAlarmsInfo(): Promise<ScheduledAlarmsInfo>;
  scheduleWaqtAlarms(options: {
    alarms: WaqtNativeAlarmPayload[];
    config?: WaqtNativeConfig;
    days?: WaqtNativeDayPayload[];
  }): Promise<{ success: boolean; count: number }>;
  cancelWaqtAlarms(): Promise<{ success: boolean }>;
  sendImmediateTestAlarm(options: {
    title: string;
    body: string;
    waqtName?: string;
  }): Promise<{ success: boolean }>;
  getLaunchNotification(): Promise<{ waqtName: string }>;
  addListener(
    eventName: 'waqtAlarmTapped' | 'waqtAlarmFired',
    listenerFunc: (data: { waqtName: string }) => void,
  ): Promise<any>;
}

const AndroidAlarmHelper = registerPlugin<AndroidAlarmHelperPlugin>('AndroidAlarmHelper');

export interface MobileMediaSessionMetadata {
  title: string;
  artist: string;
  album?: string;
  artworkUrl?: string;
  duration?: number;
}

export interface PrayerAlarmItem {
  id: number;
  name: string;
  time: Date;
  titleBn: string;
  titleEn: string;
  bodyBn: string;
  bodyEn: string;
}

export interface GeoPositionResult {
  latitude: number;
  longitude: number;
  accuracy?: number;
}

/**
 * MobileHardwareService provides a unified bridge to native mobile capabilities
 * including Capacitor native hardware plugins (Haptics, Compass, Geolocation,
 * Local Notifications / Alarms) and web standard APIs (MediaSession, Geolocation).
 */
@Injectable({ providedIn: 'root' })
export class MobileHardwareService {
  public static readonly ADHAN_CHANNEL_ID = 'adhan_prayer_channel';

  /** True when running inside Capacitor Android or iOS shell */
  readonly isNativeMobile = signal<boolean>(this.checkNativeMobile());

  /** True on Android platform */
  readonly isAndroid = signal<boolean>(this.checkAndroid());

  /** True on iOS platform */
  readonly isIos = signal<boolean>(this.checkIos());

  private channelInitialized = false;

  constructor() {
    this.initPlatformFlags();
    if (this.isNativeMobile()) {
      void this.initNotificationChannel();
    }
  }

  private checkNativeMobile(): boolean {
    if (typeof window === 'undefined') return false;
    return Capacitor.isNativePlatform();
  }

  private checkAndroid(): boolean {
    if (typeof navigator === 'undefined') return false;
    return (
      Capacitor.getPlatform() === 'android' ||
      /android/i.test(navigator.userAgent)
    );
  }

  private checkIos(): boolean {
    if (typeof navigator === 'undefined') return false;
    return (
      Capacitor.getPlatform() === 'ios' ||
      /iphone|ipad|ipod/i.test(navigator.userAgent)
    );
  }

  private initPlatformFlags(): void {
    if (typeof window !== 'undefined') {
      const update = () => {
        this.isNativeMobile.set(this.checkNativeMobile());
        this.isAndroid.set(this.checkAndroid());
        this.isIos.set(this.checkIos());
      };
      update();
      if (typeof document !== 'undefined' && document.readyState !== 'complete') {
        window.addEventListener('load', update, { once: true });
      }
    }
  }

  // =========================================================================
  // 1. TACTILE HAPTIC FEEDBACK (Tasbih, Qibla Kaaba Lock, Goals)
  // =========================================================================

  /**
   * Subtle click for Tasbih counters and toggle buttons
   */
  async hapticTap(): Promise<void> {
    try {
      if (this.isNativeMobile()) {
        await Haptics.impact({ style: ImpactStyle.Light });
        return;
      }
    } catch {
      // Fallback below
    }

    if (typeof navigator !== 'undefined' && 'vibrate' in navigator) {
      try {
        navigator.vibrate(18);
      } catch {
        // Ignore
      }
    }
  }

  /**
   * Medium feedback for completing a set of 33, 100, or a Dhikr target
   */
  async hapticSuccess(): Promise<void> {
    try {
      if (this.isNativeMobile()) {
        await Haptics.notification({ type: NotificationType.Success });
        return;
      }
    } catch {
      // Fallback below
    }

    if (typeof navigator !== 'undefined' && 'vibrate' in navigator) {
      try {
        navigator.vibrate([40, 60, 100]);
      } catch {
        // Ignore
      }
    }
  }

  /**
   * Strong distinct pulse when compass points directly (within ±3°) to Holy Kaaba
   */
  async hapticKaabaLock(): Promise<void> {
    try {
      if (this.isNativeMobile()) {
        await Haptics.impact({ style: ImpactStyle.Heavy });
        return;
      }
    } catch {
      // Fallback below
    }

    if (typeof navigator !== 'undefined' && 'vibrate' in navigator) {
      try {
        navigator.vibrate([35, 40, 50]);
      } catch {
        // Ignore
      }
    }
  }

  // =========================================================================
  // 2. MAP NAVIGATION (1-Tap Google Maps / Apple Maps Navigation)
  // =========================================================================

  /**
   * Launches native turn-by-turn navigation app to the selected Mosque
   */
  openNativeMapDirections(latitude: number, longitude: number, name?: string): void {
    if (typeof window === 'undefined') return;

    let url: string;
    if (this.isIos()) {
      const q = name ? `&q=${encodeURIComponent(name)}` : '';
      url = `https://maps.apple.com/?daddr=${latitude},${longitude}${q}`;
    } else {
      url = `https://www.google.com/maps/dir/?api=1&destination=${latitude},${longitude}`;
    }

    try {
      if (this.isNativeMobile()) {
        window.open(url, '_system');
      } else {
        window.open(url, '_blank', 'noopener,noreferrer');
      }
    } catch {
      window.location.href = url;
    }
  }

  // =========================================================================
  // 2.1 NATIVE GEOLOCATION (High-Accuracy GPS for Nearest Mosques & Qibla)
  // =========================================================================

  /**
   * Checks or requests device location permissions natively on Android/iOS
   */
  async requestLocationPermission(): Promise<boolean> {
    if (this.isNativeMobile()) {
      try {
        const check = await Geolocation.checkPermissions();
        if (check.location === 'granted' || check.coarseLocation === 'granted') {
          return true;
        }
        const req = await Geolocation.requestPermissions();
        return req.location === 'granted' || req.coarseLocation === 'granted';
      } catch (err) {
        console.warn('[MobileHardware] Native location permission error:', err);
      }
    }

    if (typeof navigator !== 'undefined' && 'geolocation' in navigator) {
      return true;
    }
    return false;
  }

  /**
   * Checks whether device location permissions are already granted
   */
  async checkLocationPermission(): Promise<boolean> {
    if (this.isNativeMobile()) {
      try {
        const check = await Geolocation.checkPermissions();
        return check.location === 'granted' || check.coarseLocation === 'granted';
      } catch {
        return false;
      }
    }

    if (typeof navigator !== 'undefined' && navigator.permissions?.query) {
      try {
        const res = await navigator.permissions.query({ name: 'geolocation' as PermissionName });
        return res.state === 'granted';
      } catch {
        return false;
      }
    }
    return false;
  }

  /**
   * Retrieves accurate GPS position using Capacitor native Geolocation on mobile
   * or HTML5 Geolocation API on web.
   */
  async getCurrentPosition(timeoutMs = 12000): Promise<GeoPositionResult | null> {
    if (this.isNativeMobile()) {
      try {
        const granted = await this.requestLocationPermission();
        if (granted) {
          const pos = await Geolocation.getCurrentPosition({
            enableHighAccuracy: true,
            timeout: timeoutMs,
            maximumAge: 10000,
          });
          if (pos && pos.coords) {
            return {
              latitude: pos.coords.latitude,
              longitude: pos.coords.longitude,
              accuracy: pos.coords.accuracy,
            };
          }
        }
      } catch (err) {
        console.warn('[MobileHardware] Native Geolocation error, falling back:', err);
      }
    }

    // Standard Browser / PWA fallback
    if (typeof navigator !== 'undefined' && navigator.geolocation) {
      return new Promise<GeoPositionResult | null>((resolve) => {
        navigator.geolocation.getCurrentPosition(
          (position) => {
            resolve({
              latitude: position.coords.latitude,
              longitude: position.coords.longitude,
              accuracy: position.coords.accuracy,
            });
          },
          (err) => {
            console.warn('[MobileHardware] HTML5 Geolocation error:', err);
            resolve(null);
          },
          {
            enableHighAccuracy: true,
            timeout: timeoutMs,
            maximumAge: 10000,
          },
        );
      });
    }

    return null;
  }

  // =========================================================================
  // 3. BACKGROUND AUDIO & LOCK-SCREEN CONTROLS (MediaSession API)
  // =========================================================================

  /**
   * Configures lock screen and Bluetooth media controls for recitation
   */
  updateMediaSession(
    metadata: MobileMediaSessionMetadata,
    handlers?: {
      onPlay?: () => void;
      onPause?: () => void;
      onNext?: () => void;
      onPrevious?: () => void;
      onSeek?: (details: MediaSessionActionDetails) => void;
    },
  ): void {
    if (typeof navigator === 'undefined' || !('mediaSession' in navigator)) return;

    try {
      const artwork = metadata.artworkUrl
        ? [
            { src: metadata.artworkUrl, sizes: '96x96', type: 'image/png' },
            { src: metadata.artworkUrl, sizes: '128x128', type: 'image/png' },
            { src: metadata.artworkUrl, sizes: '192x192', type: 'image/png' },
            { src: metadata.artworkUrl, sizes: '512x512', type: 'image/png' },
          ]
        : [
            { src: '/icons/icon-192.png', sizes: '192x192', type: 'image/png' },
            { src: '/icons/icon-512.png', sizes: '512x512', type: 'image/png' },
          ];

      navigator.mediaSession.metadata = new MediaMetadata({
        title: metadata.title,
        artist: metadata.artist,
        album: metadata.album || 'Al-Quran Al-Kareem (আল-কুরআন)',
        artwork,
      });

      if (handlers) {
        if (handlers.onPlay) {
          navigator.mediaSession.setActionHandler('play', handlers.onPlay);
        }
        if (handlers.onPause) {
          navigator.mediaSession.setActionHandler('pause', handlers.onPause);
        }
        if (handlers.onNext) {
          navigator.mediaSession.setActionHandler('nexttrack', handlers.onNext);
        }
        if (handlers.onPrevious) {
          navigator.mediaSession.setActionHandler('previoustrack', handlers.onPrevious);
        }
        if (handlers.onSeek) {
          navigator.mediaSession.setActionHandler('seekto', handlers.onSeek);
        }
      }
    } catch (err) {
      console.warn('MediaSession update error:', err);
    }
  }

  setPlaybackState(state: 'none' | 'paused' | 'playing'): void {
    if (typeof navigator !== 'undefined' && 'mediaSession' in navigator) {
      try {
        navigator.mediaSession.playbackState = state;
      } catch {
        // Ignore
      }
    }
  }

  // =========================================================================
  // 4. EXACT WAQT NOTIFICATIONS & ADHAN ALARMS (Capacitor LocalNotifications)
  // =========================================================================

  /**
   * Initializes high-importance notification channel with custom Adhan sound on Android
   */
  async initNotificationChannel(): Promise<void> {
    if (!this.isNativeMobile() || !this.isAndroid() || this.channelInitialized) return;
    try {
      await LocalNotifications.createChannel({
        id: MobileHardwareService.ADHAN_CHANNEL_ID,
        name: 'Adhan & Prayer Times',
        description: 'Real-time Waqt notifications and Adhan recitation alerts',
        sound: 'adhan.wav',
        importance: 5, // IMPORTANCE_HIGH (pops up on screen with sound)
        visibility: 1, // VISIBILITY_PUBLIC (shows on lockscreen)
        vibration: true,
        lights: true,
        lightColor: '#10b981',
      });
      this.channelInitialized = true;
      console.info('[MobileHardware] Notification channel initialized: ' + MobileHardwareService.ADHAN_CHANNEL_ID);
    } catch (err) {
      console.warn('Failed to create notification channel:', err);
    }
  }

  /**
   * Checks whether notification permission is currently granted
   */
  async checkNotificationPermission(): Promise<boolean> {
    if (this.isNativeMobile()) {
      try {
        const status = await LocalNotifications.checkPermissions();
        return status.display === 'granted';
      } catch {
        return false;
      }
    }

    if (typeof Notification !== 'undefined') {
      return Notification.permission === 'granted';
    }

    return false;
  }

  /**
   * Requests Android 13+ / iOS notification permissions natively
   */
  async requestNotificationPermission(): Promise<boolean> {
    if (this.isNativeMobile()) {
      try {
        const status = await LocalNotifications.requestPermissions();
        const granted = status.display === 'granted';
        if (granted) {
          await this.initNotificationChannel();
        }
        return granted;
      } catch (err) {
        console.warn('Native notification permission error:', err);
      }
    }

    if (typeof Notification !== 'undefined') {
      try {
        const perm = await Notification.requestPermission();
        return perm === 'granted';
      } catch {
        return false;
      }
    }

    return false;
  }

  /**
   * Cleans up any expired or already-passed pending notifications from Capacitor storage.
   * This is critical to prevent Android from batch-rescheduling past missed alarms when the app opens.
   */
  async cleanupExpiredPendingAlarms(): Promise<void> {
    if (!this.isNativeMobile()) return;
    try {
      const now = Date.now();
      const pending = await LocalNotifications.getPending();
      if (pending && pending.notifications.length > 0) {
        const expired = pending.notifications.filter((n) => {
          if (!n.schedule?.at) return false;
          const atTime = new Date(n.schedule.at).getTime();
          return atTime <= now;
        });

        if (expired.length > 0) {
          await LocalNotifications.cancel({
            notifications: expired.map((n) => ({ id: n.id })),
          });
          console.info(`[MobileHardware] Cancelled ${expired.length} expired past alarms.`);
        }
      }
    } catch (err) {
      console.warn('[MobileHardware] Error cleaning expired alarms:', err);
    }
  }

  /**
   * Clears old delivered notifications from the Android notification tray.
   */
  async clearDeliveredNotifications(): Promise<void> {
    if (!this.isNativeMobile()) return;
    try {
      await LocalNotifications.removeAllDeliveredNotifications();
    } catch {
      // Ignore
    }
  }

  /**
   * Checks if Android Exact Alarm (Alarms & Reminders) is allowed.
   */
  async checkExactAlarmPermission(): Promise<boolean> {
    if (!this.isNativeMobile() || !this.isAndroid()) return true;
    try {
      const res = await AndroidAlarmHelper.isExactAlarmGranted();
      if (res && typeof res.isGranted === 'boolean') {
        return res.isGranted;
      }
    } catch {
      // Fallback below
    }
    try {
      const res = await LocalNotifications.checkExactNotificationSetting();
      return res.exact_alarm === 'granted';
    } catch {
      return true;
    }
  }

  /**
   * Opens Android 12+ Alarms & Reminders permission settings to allow exact alarms.
   */
  async openExactAlarmSettings(): Promise<void> {
    if (!this.isNativeMobile() || !this.isAndroid()) return;
    try {
      await LocalNotifications.changeExactNotificationSetting();
    } catch {
      try {
        await AndroidAlarmHelper.openExactAlarmSettings();
      } catch (err) {
        console.warn('[MobileHardware] Failed to open exact alarm settings:', err);
      }
    }
  }

  /**
   * Checks whether the app is whitelisted from Android battery optimizations (Unrestricted).
   */
  async isBatteryOptimizationIgnored(): Promise<boolean> {
    if (!this.isNativeMobile() || !this.isAndroid()) return true;
    try {
      const res = await AndroidAlarmHelper.isBatteryOptimizationIgnored();
      return Boolean(res?.isIgnored);
    } catch {
      return true;
    }
  }

  /**
   * Triggers system prompt to exclude app from battery optimization (Allow background running).
   */
  async requestIgnoreBatteryOptimization(): Promise<void> {
    if (!this.isNativeMobile() || !this.isAndroid()) return;
    try {
      await AndroidAlarmHelper.requestIgnoreBatteryOptimization();
    } catch (err) {
      console.warn('[MobileHardware] Failed to request battery optimization ignore:', err);
      void this.openBatteryOptimizationSettings();
    }
  }

  /**
   * Opens Android Battery Optimization settings to allow user to set app to 'Unrestricted'
   * so Android Doze Mode never suspends real-time prayer alarms.
   */
  async openBatteryOptimizationSettings(): Promise<void> {
    if (!this.isNativeMobile() || !this.isAndroid()) return;
    try {
      await AndroidAlarmHelper.openBatteryOptimizationSettings();
    } catch (err) {
      console.warn('[MobileHardware] Failed to open battery optimization settings:', err);
    }
  }

  /**
   * Opens device manufacturer specific Autostart / Background activity settings (Xiaomi, Samsung, Oppo, Vivo, etc.).
   */
  async openAutoStartSettings(): Promise<void> {
    if (!this.isNativeMobile() || !this.isAndroid()) return;
    try {
      await AndroidAlarmHelper.openAutoStartSettings();
    } catch (err) {
      console.warn('[MobileHardware] Failed to open autostart settings:', err);
      void this.openAppSettings();
    }
  }

  /**
   * Opens Android Application Details Settings.
   */
  async openAppSettings(): Promise<void> {
    if (!this.isNativeMobile() || !this.isAndroid()) return;
    try {
      await AndroidAlarmHelper.openAppSettings();
    } catch (err) {
      console.warn('[MobileHardware] Failed to open app settings:', err);
    }
  }

  /**
   * Checks whether Android 11+ "Pause app activity if unused" / permission auto-revoke is disabled.
   */
  async isAutoRevokeWhitelisted(): Promise<boolean> {
    if (!this.isNativeMobile() || !this.isAndroid()) return true;
    try {
      const res = await AndroidAlarmHelper.isAutoRevokeWhitelisted();
      return Boolean(res?.isWhitelisted);
    } catch {
      return true;
    }
  }

  /**
   * Opens Android Unused App Restrictions / App Info settings so user can keep app active indefinitely.
   */
  async openUnusedAppSettings(): Promise<void> {
    if (!this.isNativeMobile() || !this.isAndroid()) return;
    try {
      await AndroidAlarmHelper.openUnusedAppSettings();
    } catch (err) {
      console.warn('[MobileHardware] Failed to open unused app settings:', err);
      void this.openAppSettings();
    }
  }

  /**
   * Checks whether Android 14+ full-screen intent is permitted for lockscreen alerts.
   */
  async canUseFullScreenIntent(): Promise<boolean> {
    if (!this.isNativeMobile() || !this.isAndroid()) return true;
    try {
      const res = await AndroidAlarmHelper.canUseFullScreenIntent();
      return Boolean(res?.isGranted);
    } catch {
      return true;
    }
  }

  /**
   * Opens Android 14+ full-screen intent permission settings.
   */
  async openFullScreenIntentSettings(): Promise<void> {
    if (!this.isNativeMobile() || !this.isAndroid()) return;
    try {
      await AndroidAlarmHelper.openFullScreenIntentSettings();
    } catch (err) {
      console.warn('[MobileHardware] Failed to open full-screen intent settings:', err);
    }
  }

  /**
   * Returns live scheduled alarm state from native Android AlarmManager & SharedPreferences.
   */
  async getScheduledAlarmsInfo(): Promise<ScheduledAlarmsInfo> {
    if (!this.isNativeMobile() || !this.isAndroid()) {
      return { count: 0, nextTriggerAtMillis: 0, nextWaqtName: '', alarmClockArmed: false };
    }
    try {
      return await AndroidAlarmHelper.getScheduledAlarmsInfo();
    } catch {
      return { count: 0, nextTriggerAtMillis: 0, nextWaqtName: '', alarmClockArmed: false };
    }
  }

  private isSchedulingAlarms = false;
  private pendingSchedulePayload: {
    prayers: PrayerAlarmItem[];
    config?: WaqtNativeConfig;
    days?: WaqtNativeDayPayload[];
  } | null = null;

  /**
   * Schedules precise Waqt Adhan notifications.
   * Coalesces concurrent requests so a fast update (e.g. full calendar arriving after today's
   * timings) is never dropped. Never cancels existing native alarms simply because a transient
   * list was empty; explicit disabling uses cancelAllPrayerAlarms().
   */
  async schedulePrayerAlarms(
    prayers: PrayerAlarmItem[],
    config?: WaqtNativeConfig,
    days?: WaqtNativeDayPayload[],
  ): Promise<void> {
    if (!this.isNativeMobile()) return;
    if (this.isSchedulingAlarms) {
      this.pendingSchedulePayload = { prayers, config, days };
      return;
    }
    this.isSchedulingAlarms = true;

    try {
      await this.initNotificationChannel();

      // Clean up past expired alarms and delivered notifications so old ones never pile up
      await this.cleanupExpiredPendingAlarms();

      // Cancel legacy Capacitor LocalNotifications to prevent TimedNotificationPublisher
      // from holding inexact alarms that burst when app opens
      try {
        const pending = await LocalNotifications.getPending();
        if (pending && pending.notifications.length > 0) {
          await LocalNotifications.cancel({
            notifications: pending.notifications.map((n) => ({ id: n.id })),
          });
        }
      } catch {
        // Non-critical
      }

      const now = Date.now();
      // Ensure we only schedule alarms at least 15 seconds into the future
      const upcoming = prayers.filter((p) => p.time.getTime() > now + 15000);

      // Android: Native AlarmManager.setAlarmClock() + WorkManager + on-device calculator fallback
      if (this.isAndroid()) {
        const nativeAlarms = upcoming.map((p) => ({
          id: p.id,
          name: p.name,
          time: p.time.getTime(),
          title: p.titleBn,
          body: p.bodyBn,
        }));

        // Even when upcoming is empty (e.g., opened offline or after Isha on month end),
        // pass config/days so native WaqtAlarmScheduler keeps future days scheduled!
        if (nativeAlarms.length > 0 || config) {
          const result = await AndroidAlarmHelper.scheduleWaqtAlarms({
            alarms: nativeAlarms,
            config,
            days,
          });
          console.info(`[MobileHardware] Native setAlarmClock scheduled ${result.count} Waqt alarms.`);
        }
      } else {
        if (upcoming.length === 0) {
          return;
        }
        // iOS / Non-Android fallback via Capacitor LocalNotifications
        const notifications = upcoming.map((p) => ({
          id: p.id,
          title: p.titleBn,
          body: p.bodyBn,
          largeBody: p.bodyBn,
          schedule: { at: p.time, allowWhileIdle: true },
          channelId: MobileHardwareService.ADHAN_CHANNEL_ID,
          sound: 'adhan.wav',
          smallIcon: 'ic_stat_quran',
          iconColor: '#10b981',
          extra: {
            waqtName: p.name,
            timeStr: p.time.toISOString(),
          },
        }));

        await LocalNotifications.schedule({ notifications });
        console.info(`[MobileHardware] Scheduled ${notifications.length} alarms via LocalNotifications.`);
      }
    } catch (err) {
      console.warn('[MobileHardware] Error scheduling prayer alarms:', err);
    } finally {
      this.isSchedulingAlarms = false;
      if (this.pendingSchedulePayload) {
        const next = this.pendingSchedulePayload;
        this.pendingSchedulePayload = null;
        void this.schedulePrayerAlarms(next.prayers, next.config, next.days);
      }
    }
  }

  /**
   * Cancels all scheduled prayer alarms (e.g. when notifications are turned off)
   */
  async cancelAllPrayerAlarms(): Promise<void> {
    if (!this.isNativeMobile()) return;
    try {
      if (this.isAndroid()) {
        await AndroidAlarmHelper.cancelWaqtAlarms().catch(() => {});
      }
      const pending = await LocalNotifications.getPending();
      if (pending && pending.notifications.length > 0) {
        await LocalNotifications.cancel({
          notifications: pending.notifications.map((n) => ({ id: n.id })),
        });
      }
      console.info('[MobileHardware] All prayer alarms cancelled.');
    } catch (err) {
      console.warn('Failed to cancel prayer alarms:', err);
    }
  }

  /**
   * Triggers an immediate test notification with Adhan audio to verify notifications on phone
   */
  async sendImmediateNotification(
    title: string,
    body: string,
    extra?: Record<string, unknown>,
  ): Promise<void> {
    if (!this.isNativeMobile()) return;
    try {
      await this.initNotificationChannel();

      if (this.isAndroid()) {
        await AndroidAlarmHelper.sendImmediateTestAlarm({
          title,
          body,
          waqtName: (extra?.['waqtName'] as string) || 'asr',
        });
        console.info('[MobileHardware] Immediate native test alarm triggered');
        return;
      }

      const testId = Math.floor(Math.random() * 90000) + 10000;
      await LocalNotifications.schedule({
        notifications: [
          {
            id: testId,
            title,
            body,
            largeBody: body,
            schedule: { at: new Date(Date.now() + 500), allowWhileIdle: true },
            channelId: MobileHardwareService.ADHAN_CHANNEL_ID,
            sound: 'adhan.wav',
            smallIcon: 'ic_stat_quran',
            iconColor: '#10b981',
            extra: extra ?? {},
          },
        ],
      });
      console.info('[MobileHardware] Immediate test notification scheduled');
    } catch (err) {
      console.warn('Failed to send immediate notification:', err);
    }
  }

  /**
   * Schedules a real AlarmClock test alarm 10 seconds into the future.
   * Allows the user to lock their phone and verify that the display turns on,
   * Adhan sounds, and the notification banner appears in deep sleep.
   */
  async scheduleTestDeepSleepAlarm(): Promise<boolean> {
    if (!this.isNativeMobile() || !this.isAndroid()) return false;
    try {
      await this.initNotificationChannel();
      const now = Date.now();
      const testAlarm = [
        {
          id: 99999,
          name: 'test',
          time: now + 10000,
          title: '🕌 পরীক্ষা: ডিপ-স্লিপ আযান ও নোটিফিকেশন',
          body: 'আলহামদুলিল্লাহ! ডিপ-স্লিপ মোডেও আযান নোটিফিকেশন সফলভাবে কাজ করছে।',
        },
      ];
      await AndroidAlarmHelper.scheduleWaqtAlarms({ alarms: testAlarm });
      console.info('[MobileHardware] Scheduled 10-second deep-sleep test alarm in AlarmManager.setAlarmClock');
      return true;
    } catch (err) {
      console.warn('Failed to schedule deep sleep test alarm:', err);
      return false;
    }
  }

  /**
   * Listens for user tapping a prayer notification to open the app and trigger Adhan modal
   */
  initNotificationListener(onTap: (waqtName?: string) => void): void {
    if (!this.isNativeMobile()) return;
    try {
      // 1. Listen to native AndroidAlarmHelper notification tap
      if (this.isAndroid()) {
        void AndroidAlarmHelper.addListener('waqtAlarmTapped', (data) => {
          if (data?.waqtName) {
            onTap(data.waqtName);
          }
        });

        // Also check if app was opened/resumed via notification tap
        void AndroidAlarmHelper.getLaunchNotification().then((data) => {
          if (data?.waqtName) {
            onTap(data.waqtName);
          }
        });
      }

      // 2. LocalNotifications action listener for iOS / fallback
      void LocalNotifications.addListener('localNotificationActionPerformed', (notification) => {
        const extra = notification.notification?.extra;
        onTap(extra?.waqtName);
      });
    } catch (err) {
      console.warn('Failed to register notification action listener:', err);
    }
  }

  // =========================================================================
  // 5. MOBILE HALAL SHIELD & PRIVATE DNS LAUNCHER
  // =========================================================================

  /**
   * DNS hostnames for Private DNS configuration
   */
  readonly privateDnsHostnames = [
    {
      id: 'cloudflare',
      name: 'Cloudflare Family (1.1.1.3)',
      hostname: 'family.cloudflare-dns.com',
      desc: '100% blocks adult websites and malicious domains automatically across all browsers.',
    },
    {
      id: 'adguard',
      name: 'AdGuard Family Protection',
      hostname: 'dns-family.adguard.com',
      desc: 'Blocks adult content and intrusive ads across all apps and browsers.',
    },
  ];

  /**
   * Opens Android Network & Internet Settings where Private DNS is located
   */
  openAndroidDnsSettings(): void {
    if (typeof window === 'undefined') return;

    if (this.isAndroid()) {
      try {
        window.location.href = 'intent:#Intent;action=android.settings.WIRELESS_SETTINGS;end';
        return;
      } catch {
        try {
          window.location.href = 'intent:#Intent;action=android.settings.NETWORK_OPERATOR_SETTINGS;end';
          return;
        } catch {
          try {
            window.location.href = 'intent:#Intent;action=android.settings.SETTINGS;end';
          } catch {
            // Fallback
          }
        }
      }
    }
  }

  /**
   * Copies Private DNS hostname to clipboard with 1 tap
   */
  async copyDnsHostname(hostname: string): Promise<boolean> {
    try {
      if (typeof navigator !== 'undefined' && navigator.clipboard) {
        await navigator.clipboard.writeText(hostname);
        await this.hapticTap();
        return true;
      }
    } catch {
      // Fallback
    }
    return false;
  }
}
