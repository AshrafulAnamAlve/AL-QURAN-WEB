import { Injectable, computed, effect, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { AudioPlayerService } from './audio-player';
import { LanguageService } from './language';
import { PrayerTimesService } from './prayer';

export interface DesktopAppInfo {
  version: string;
  name: string;
  platform: string;
  arch: string;
  isPackaged: boolean;
}

declare global {
  interface Window {
    desktopApi?: {
      platform: string;
      isDesktop: boolean;
      notify: (title: string, body: string, icon?: string) => void;
      updatePrayerStatus: (waqtName: string, countdownText: string) => void;
      minimize: () => void;
      maximize: () => void;
      close: () => void;
      quit: () => void;
      getAppInfo: () => Promise<DesktopAppInfo>;
      onNavigate: (callback: (route: string) => void) => void;
      onToggleAdhanMute: (callback: (muted: boolean) => void) => void;
      setAdhanMuted: (muted: boolean) => void;
      onNotificationClick: (callback: () => void) => void;
      onMediaControl: (callback: (action: 'play-pause' | 'next' | 'prev') => void) => void;
      // Background Adhan & Prayer Alerts
      setAutostart: (enabled: boolean) => Promise<boolean>;
      getAutostart: () => Promise<boolean>;
      notifyAdhanState: (isPlaying: boolean) => void;
      onStopAdhan: (callback: () => void) => void;
      onTogglePrayerAlerts: (callback: (enabled: boolean) => void) => void;
      onToggleAutoAdhan: (callback: (enabled: boolean) => void) => void;
      setPrayerAlertsEnabled: (enabled: boolean) => void;
      setAutoAdhanEnabled: (enabled: boolean) => void;
      // System-wide Halal Blocker Shield
      getShieldStatus: () => Promise<{ enabled: boolean; dnsServers: string[]; error?: string }>;
      setShield: (enabled: boolean) => Promise<{ success: boolean; enabled: boolean; error?: string }>;
      onToggleShieldFromTray: (callback: () => void) => void;
    };
  }
}

export const DESKTOP_DOWNLOAD_LINKS = {
  releasePage: 'https://github.com/AshrafulAnamAlve/AL-QURAN-WEB/releases',
  portableExe: 'https://github.com/AshrafulAnamAlve/AL-QURAN-WEB/releases/download/v1.1.0/Al-Quran-Portable-1.1.0.exe',
  setupExe: 'https://github.com/AshrafulAnamAlve/AL-QURAN-WEB/releases/download/v1.1.0/Al-Quran-Setup-1.1.0.exe',
  extensionZip: 'downloads/al-quran-halal-shield-latest.zip',
  extensionZipVersioned: 'downloads/al-quran-halal-shield-v1.1.0.zip',
  extensionGitHub: 'https://github.com/AshrafulAnamAlve/AL-QURAN-WEB/tree/main/extension',
  androidApk: 'downloads/AlQuran-Android.apk',
  androidApkGitHub: 'https://github.com/AshrafulAnamAlve/AL-QURAN-WEB/releases/download/v1.4.1-mobile/AlQuran-Android.apk',
  mobileVersion: '1.4.1',
};

export interface MobileVersionRelease {
  version: string;
  date: string;
  isLatest?: boolean;
  apkSize: string;
  titleBn: string;
  titleEn: string;
  highlightsBn: string[];
  highlightsEn: string[];
}

export const MOBILE_VERSION_HISTORY: MobileVersionRelease[] = [
  {
    version: 'v1.4.1',
    date: '28 Nov 2026',
    isLatest: true,
    apkSize: '~46.4 MB',
    titleBn: 'অফলাইন অ্যাস্ট্রোনমিক্যাল ওয়াক্ত ইঞ্জিন, WorkManager ও টেকনো ডিপ-স্লিপ আযান',
    titleEn: 'Offline Astronomical Engine, WorkManager Auto-Replenish & Deep-Sleep Adhan',
    highlightsBn: [
      'ডিভাইসে অফলাইন PrayerTimeCalculator ও প্রতি ৬ ঘণ্টায় WorkManager ব্যাকগ্রাউন্ড অ্যালার্ম রিপ্লেনিশ',
      'টেকনো (HiOS) ও অ্যান্ড্রয়েড ১৪-তে ডিপ-স্লিপ আযান, লকস্ক্রিন ওয়েক-আপ ও Direct Boot সাপোর্ট',
      'সেটিংস পেজে অব্যবহৃত অ্যাপ পজ বন্ধের শর্টকাট, লাইভ শিডিউলড অ্যালার্ম কাউন্ট ও ১০ সেকেন্ডের টেস্ট বাটন',
      'নূর AI (Gemini) আপডেটেড API কী ও অ্যান্টি-বার্স্ট পুরনো নোটিফিকেশন সুরক্ষা',
    ],
    highlightsEn: [
      'On-device astronomical PrayerTimeCalculator & 6-hour WorkManager background replenish engine',
      'Tecno (HiOS) & Android 14 Deep-Sleep Adhan, Lockscreen Wake-up & Direct Boot support',
      'Unused-app hibernation exemption shortcut, live Armed Alarms diagnostics & 10s deep-sleep test in Settings',
      'Updated Noor AI Gemini API key & anti-burst stale notification protection',
    ],
  },
  {
    version: 'v1.4.0',
    date: '10 Nov 2026',
    isLatest: false,
    apkSize: '~27.5 MB',
    titleBn: 'নবীগণের জীবনী, ডিপ-স্লিপ ওয়াক্ত আজান ও মোবাইল ইউআই রিফ্রেশ',
    titleEn: 'Stories of the Prophets, Deep-Sleep Adhan Alarms & UI Refresh',
    highlightsBn: [
      'পবিত্র কুরআনে বর্ণিত সকল ২৫ জন নবীর প্রামাণ্য জীবনী ও দ্বিভাষিক (বাংলা ও ইংরেজি) অডিও পাঠ',
      'ডিপ-স্লিপ স্ক্রিন ওয়েক ও লকস্ক্রিন ফুল-স্ক্রিন ওয়াক্ত আজান অ্যালার্ম ডেলিভারি',
      'হার্ডওয়্যার অ্যালার্ম অডিও স্ট্রিম ও ১৪ দিনের স্বয়ংক্রিয় ওয়াক্ত রিনিউয়াল ইঞ্জিন',
      'হোম স্ক্রিনে ৩x৩ কুইক অ্যাকশন গ্রিড ও অপ্টিমাইজড জিরো-কাটঅফ মোবাইল মেনু ড্রয়ার',
      'ইউনিভার্সাল ইসলামিক নূর AI চ্যাট সিস্টেম ও নির্ভুল প্রশ্ন অনুধাবন নির্দেশিকা',
    ],
    highlightsEn: [
      'Complete biographies of all 25 Prophets with bilingual Bangla/English text and audio narration',
      'Deep-sleep screen wake & lockscreen full-screen Adhan alarm delivery intent',
      'Hardware alarm audio stream playback & self-healing 14-day auto-replenish engine',
      'Symmetric 3x3 quick action home grid & zero-blowout mobile navigation drawer',
      'Universal Islamic Noor AI companion with smart question intent understanding',
    ],
  },
  {
    version: 'v1.3.0',
    date: '1 Nov 2026',
    apkSize: '~5.9 MB',
    titleBn: 'নতুন অর্থবহ লোগো ও ব্র্যান্ডিং রিফ্রেশ',
    titleEn: 'Official Logo & Complete Brand Redesign',
    highlightsBn: [
      'অফিসিয়াল পবিত্র কুরআন ও রেহাল কাঠের স্ট্যান্ড সংবলিত নতুন অর্থবহ লোগো',
      'উচ্চ-রেজ্যুলেশন এডাপ্টিভ লঞ্চার আইকন (ফুল-রেজ্যুলেশন ও সার্কেল মাস্ক)',
      'ওয়েব, মোবাইল, ডেস্কটপ ও এক্সটেনশনে ইউনিফাইড ইসলামিক ব্র্যান্ডিং',
      'সর্বাধুনিক অ্যান্ড্রয়েড ১৫ কমপ্যাটিবিলিটি ও সরাসরি লেটেস্ট এপিকে ডাউনলোড',
    ],
    highlightsEn: [
      'Official Sacred Mushaf on wooden Rehal with Crescent & Star emblem',
      'High-DPI Adaptive launcher icons across all screen densities',
      'Unified Islamic brand identity across Web, Mobile, Desktop, and Extension',
      'Android 15 compatibility & direct latest APK release',
    ],
  },
  {
    version: 'v1.2.0',
    date: '31 Oct 2026',
    apkSize: '~5.9 MB',
    titleBn: 'কম্পাস স্মুথনেস ও ব্যাকগ্রাউন্ড ব্যাটারি অপ্টিমাইজেশন',
    titleEn: 'Smooth Compass & Battery Optimization',
    highlightsBn: [
      '৬০/১২০Hz বাটার-স্মুথ কিবলা কম্পাস (rAF ইন্টারপোলেশন)',
      'ব্যাকগ্রাউন্ড ব্যাটারি সেভার ও এক্সাক্ট অ্যালার্ম সেটিংস ইন্টিগ্রেশন',
      'অতীতের মেয়াদোত্তীর্ণ আজানের অটো-ক্লিনআপ সিস্টেম',
      'মোবাইল স্ক্রিন রেসপনসিভনেস ও নচ/সেফ এরিয়া ফাইন-টিউনিং',
      'কাস্টম এডাপ্টিভ লঞ্চার আইকন ভেক্টর অপ্টিমাইজেশন',
    ],
    highlightsEn: [
      'Butter-smooth 60/120Hz rAF Qibla Compass interpolation',
      'Direct Android Battery Optimization & Exact Alarms shortcuts',
      'Automatic purge of expired past alarms on app resume',
      'Refined touch padding and safe-area insets across 15+ pages',
      'Optimized adaptive vector launcher icons',
    ],
  },
  {
    version: 'v1.1.0',
    date: '28 Oct 2026',
    apkSize: '~5.2 MB',
    titleBn: 'ফ্লোটিং আইল্যান্ড ডক ও হার্ডওয়্যার কিবলা',
    titleEn: 'Floating Island Dock & Hardware Qibla',
    highlightsBn: [
      '৩২px ফ্রস্টেড গ্লাস ফ্লোটিং আইল্যান্ড বটম ডক ও স্যাঙ্কচুয়ারি হাব',
      'হার্ডওয়্যার ম্যাগনেটোমিটার কিবলা কম্পাস ও হ্যাপটিক স্পর্শ',
      'মাল্টি-ডে ব্যাকগ্রাউন্ড আজান শিডিউলিং ও মাসিক ক্যালেন্ডার',
      'নেটিভ স্ট্যাটাস বার নোটিফিকেশন আইকন',
    ],
    highlightsEn: [
      'Floating Acrylic Island Dock with center Sanctuary Hub',
      'Hardware 3D magnetometer compass with tactile haptics',
      'Multi-day background Waqt Adhan scheduling',
      'Custom Android status bar notification icon',
    ],
  },
  {
    version: 'v1.0.0',
    date: '27 Oct 2026',
    apkSize: '~4.8 MB',
    titleBn: 'অফিশিয়াল ক্রস-প্ল্যাটফর্ম অ্যান্ড্রয়েড রিলিজ',
    titleEn: 'Official Android Launch',
    highlightsBn: [
      '১১৪ সূরা ও ৩০ পারা অফলাইন মুসহাফ',
      '৩৬,০০০+ প্রামাণ্য হাদিস ভাণ্ডার',
      'ডিজিটাল তসবিহ ও ৯৯ নাম',
    ],
    highlightsEn: [
      'Complete 114 Surahs and 30 Juz reading',
      '36,000+ authentic Hadith library',
      'Digital Tasbih and 99 Beautiful Names of Allah',
    ],
  },
];

export interface DesktopShortcut {
  key: string;
  descriptionBn: string;
  descriptionEn: string;
  category: 'audio' | 'navigation' | 'general';
}

export const DESKTOP_SHORTCUTS: DesktopShortcut[] = [
  {
    key: 'Media Play/Pause or Space',
    descriptionBn: 'কুরআন তিলাওয়াত শুরু বা বন্ধ করুন',
    descriptionEn: 'Play or pause Quran recitation',
    category: 'audio',
  },
  {
    key: 'Media Next Track',
    descriptionBn: 'পরবর্তী আয়াতে যান',
    descriptionEn: 'Jump to next ayah',
    category: 'audio',
  },
  {
    key: 'Media Previous Track',
    descriptionBn: 'পূর্ববর্তী আয়াতে ফিরে যান',
    descriptionEn: 'Jump to previous ayah',
    category: 'audio',
  },
  {
    key: 'M',
    descriptionBn: 'আজান সাউন্ড মিউট বা আনমিউট করুন',
    descriptionEn: 'Mute or unmute Adhan sound',
    category: 'audio',
  },
  {
    key: 'Ctrl + K or /',
    descriptionBn: 'সার্চ ও অনুসন্ধান প্যানেল খুলুন',
    descriptionEn: 'Open instant search dialog',
    category: 'navigation',
  },
  {
    key: 'Esc',
    descriptionBn: 'যেকোনো সক্রিয় মোডাল বা পপআপ বন্ধ করুন',
    descriptionEn: 'Dismiss active dialog or modal',
    category: 'general',
  },
];

@Injectable({ providedIn: 'root' })
export class DesktopService {
  private readonly prayerService = inject(PrayerTimesService);
  private readonly lang = inject(LanguageService);
  private readonly router = inject(Router, { optional: true });
  private readonly audioPlayer = inject(AudioPlayerService, { optional: true });

  readonly isDesktop = (): boolean => {
    return typeof window !== 'undefined' && !!window.desktopApi?.isDesktop;
  };

  readonly platform = (): string => {
    return typeof window !== 'undefined' && window.desktopApi?.platform
      ? window.desktopApi.platform
      : 'web';
  };

  /** Controls display of the Desktop App download and shortcuts modal on the website */
  readonly showDownloadModal = signal<boolean>(false);
  readonly modalTab = signal<'download' | 'extension' | 'shortcuts'>('download');

  readonly downloadLinks = DESKTOP_DOWNLOAD_LINKS;
  readonly shortcuts = DESKTOP_SHORTCUTS;
  readonly mobileVersionHistory = MOBILE_VERSION_HISTORY;

  openDownloadModal(tab: 'download' | 'extension' | 'shortcuts' = 'download'): void {
    this.modalTab.set(tab);
    this.showDownloadModal.set(true);
  }

  closeDownloadModal(): void {
    this.showDownloadModal.set(false);
  }

  constructor() {
    this.setupDesktopStyles();
    this.setupTrayPrayerSync();
    this.setupTrayNavigation();
    this.setupMediaControl();
    this.setupShieldSync();
  }

  private setupShieldSync(): void {
    if (!this.isDesktop()) return;

    // Check initial DNS shield status
    this.checkShieldStatus();

    // Listen for tray menu toggle clicks
    if (window.desktopApi?.onToggleShieldFromTray) {
      window.desktopApi.onToggleShieldFromTray(() => {
        this.toggleShield();
      });
    }
  }

  private setupDesktopStyles(): void {
    if (this.isDesktop() && typeof document !== 'undefined') {
      document.body.classList.add('is-desktop');
    }
  }

  private setupTrayPrayerSync(): void {
    if (!this.isDesktop()) return;

    // Reactively stream next prayer countdown to the Desktop System Tray
    effect(() => {
      const next = this.prayerService.nextPrayer();
      if (next && window.desktopApi) {
        const waqt = this.lang.isBn() ? next.prayer.banglaName : next.prayer.name;
        const countdown = next.formattedCountdown;
        window.desktopApi.updatePrayerStatus(waqt, countdown);
      }
    });
  }

  private setupTrayNavigation(): void {
    if (!this.isDesktop() || !window.desktopApi?.onNavigate) return;

    window.desktopApi.onNavigate((route: string) => {
      if (this.router) {
        this.router.navigate([route]);
      }
    });
  }

  private setupMediaControl(): void {
    if (!this.isDesktop() || !window.desktopApi?.onMediaControl) return;

    window.desktopApi.onMediaControl((action) => {
      if (!this.audioPlayer) return;
      if (action === 'play-pause') {
        this.audioPlayer.toggle();
      } else if (action === 'next') {
        this.audioPlayer.next();
      } else if (action === 'prev') {
        this.audioPlayer.previous();
      }
    });
  }

  /** Bi-directional sync: Notify system tray about Adhan mute state */
  setTrayAdhanMuted(muted: boolean): void {
    if (this.isDesktop() && window.desktopApi?.setAdhanMuted) {
      window.desktopApi.setAdhanMuted(muted);
    }
  }

  /** Subscribe to Adhan mute toggle initiated from system tray context menu */
  onToggleAdhanMute(callback: (muted: boolean) => void): void {
    if (this.isDesktop() && window.desktopApi?.onToggleAdhanMute) {
      window.desktopApi.onToggleAdhanMute(callback);
    }
  }

  /** Subscribe to native desktop notification click events */
  onNotificationClick(callback: () => void): void {
    if (this.isDesktop() && window.desktopApi?.onNotificationClick) {
      window.desktopApi.onNotificationClick(callback);
    }
  }

  /** Informs desktop tray about active Adhan playing state */
  notifyAdhanPlaying(isPlaying: boolean): void {
    if (this.isDesktop() && window.desktopApi?.notifyAdhanState) {
      window.desktopApi.notifyAdhanState(isPlaying);
    }
  }

  /** Subscribe to Stop Adhan requested from desktop system tray */
  onStopAdhan(callback: () => void): void {
    if (this.isDesktop() && window.desktopApi?.onStopAdhan) {
      window.desktopApi.onStopAdhan(callback);
    }
  }

  /** Subscribe to Prayer Alerts toggle requested from desktop system tray */
  onTogglePrayerAlerts(callback: (enabled: boolean) => void): void {
    if (this.isDesktop() && window.desktopApi?.onTogglePrayerAlerts) {
      window.desktopApi.onTogglePrayerAlerts(callback);
    }
  }

  /** Subscribe to Auto Adhan toggle requested from desktop system tray */
  onToggleAutoAdhan(callback: (enabled: boolean) => void): void {
    if (this.isDesktop() && window.desktopApi?.onToggleAutoAdhan) {
      window.desktopApi.onToggleAutoAdhan(callback);
    }
  }

  /** Sync prayer alerts enabled state to desktop tray */
  setPrayerAlertsEnabled(enabled: boolean): void {
    if (this.isDesktop() && window.desktopApi?.setPrayerAlertsEnabled) {
      window.desktopApi.setPrayerAlertsEnabled(enabled);
    }
  }

  /** Sync auto adhan enabled state to desktop tray */
  setAutoAdhanEnabled(enabled: boolean): void {
    if (this.isDesktop() && window.desktopApi?.setAutoAdhanEnabled) {
      window.desktopApi.setAutoAdhanEnabled(enabled);
    }
  }

  /** Get Windows startup autostart state */
  async getAutostart(): Promise<boolean> {
    if (this.isDesktop() && window.desktopApi?.getAutostart) {
      return window.desktopApi.getAutostart();
    }
    return false;
  }

  /** Set Windows startup autostart state */
  async setAutostart(enabled: boolean): Promise<boolean> {
    if (this.isDesktop() && window.desktopApi?.setAutostart) {
      return window.desktopApi.setAutostart(enabled);
    }
    return false;
  }

  /** Triggers a native OS notification banner */
  sendNotification(title: string, body: string, icon?: string): void {
    if (this.isDesktop() && window.desktopApi) {
      window.desktopApi.notify(title, body, icon);
    } else if (typeof Notification !== 'undefined' && Notification.permission === 'granted') {
      try {
        new Notification(title, { body, icon });
      } catch {
        // Ignored
      }
    }
  }

  // System-wide Halal Blocker Shield
  readonly isShieldActive = signal<boolean>(false);
  readonly isShieldLoading = signal<boolean>(false);
  readonly shieldError = signal<string | null>(null);

  /** Check current system-wide shield status on Windows */
  async checkShieldStatus(): Promise<boolean> {
    if (this.isDesktop() && window.desktopApi?.getShieldStatus) {
      try {
        const res = await window.desktopApi.getShieldStatus();
        this.isShieldActive.set(res.enabled);
        return res.enabled;
      } catch (err) {
        console.warn('[DesktopService] Could not check shield status:', err);
      }
    }
    return false;
  }

  /** Enable or disable system-wide shield on Windows */
  async toggleShield(targetState?: boolean): Promise<boolean> {
    if (!this.isDesktop() || !window.desktopApi?.setShield) {
      return false;
    }

    const next = typeof targetState === 'boolean' ? targetState : !this.isShieldActive();
    this.isShieldLoading.set(true);
    this.shieldError.set(null);

    try {
      const res = await window.desktopApi.setShield(next);
      this.isShieldActive.set(res.enabled);
      if (!res.success && res.error) {
        this.shieldError.set(res.error);
      }
      return res.enabled;
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : String(err);
      this.shieldError.set(msg);
      return this.isShieldActive();
    } finally {
      this.isShieldLoading.set(false);
    }
  }

  minimize(): void {
    window.desktopApi?.minimize();
  }

  maximize(): void {
    window.desktopApi?.maximize();
  }

  close(): void {
    window.desktopApi?.close();
  }

  quit(): void {
    window.desktopApi?.quit();
  }

  async getAppInfo(): Promise<DesktopAppInfo | null> {
    if (this.isDesktop() && window.desktopApi) {
      return window.desktopApi.getAppInfo();
    }
    return null;
  }
}
