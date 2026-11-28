import { TestBed } from '@angular/core/testing';
import { describe, expect, it, beforeEach, vi } from 'vitest';
import { MobileHardwareService, PrayerAlarmItem, WaqtNativeConfig } from './mobile-hardware.service';

describe('MobileHardwareService', () => {
  let service: MobileHardwareService;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [MobileHardwareService],
    });
    service = TestBed.inject(MobileHardwareService);
  });

  it('should be created', () => {
    expect(service).toBeTruthy();
  });

  it('returns safe default schedule info on non-native web', async () => {
    const info = await service.getScheduledAlarmsInfo();
    expect(info.count).toBe(0);
    expect(info.alarmClockArmed).toBe(false);
  });

  it('does not drop concurrent schedulePrayerAlarms calls when scheduling is in progress', async () => {
    vi.spyOn(service, 'isNativeMobile').mockReturnValue(true);
    vi.spyOn(service, 'isAndroid').mockReturnValue(true);
    vi.spyOn(service, 'initNotificationChannel').mockResolvedValue();
    vi.spyOn(service, 'cleanupExpiredPendingAlarms').mockResolvedValue();

    // Mock AndroidAlarmHelper indirectly via private schedulePrayerAlarms queue behavior
    const firstBatch: PrayerAlarmItem[] = [
      {
        id: 1,
        name: 'fajr',
        time: new Date(Date.now() + 3600_000),
        titleBn: 'Fajr',
        titleEn: 'Fajr',
        bodyBn: 'Body',
        bodyEn: 'Body',
      },
    ];
    const secondBatch: PrayerAlarmItem[] = [
      {
        id: 2,
        name: 'dhuhr',
        time: new Date(Date.now() + 7200_000),
        titleBn: 'Dhuhr',
        titleEn: 'Dhuhr',
        bodyBn: 'Body',
        bodyEn: 'Body',
      },
    ];
    const config: WaqtNativeConfig = {
      latitude: 23.81,
      longitude: 90.41,
      city: 'Dhaka',
      methodId: 1,
      school: 1,
      timezoneId: 'Asia/Dhaka',
      isBn: true,
      enabled: true,
      autoPlayAdhan: true,
      defaultMuted: false,
      volume: 0.8,
      fajr: true,
      sunrise: false,
      dhuhr: true,
      asr: true,
      maghrib: true,
      isha: true,
    };

    const p1 = service.schedulePrayerAlarms(firstBatch, config);
    const p2 = service.schedulePrayerAlarms(secondBatch, config);

    await Promise.all([p1, p2]);
    // Verify pending queue drained cleanly and allows another run
    await expect(service.schedulePrayerAlarms([], config)).resolves.toBeUndefined();
  });
});
