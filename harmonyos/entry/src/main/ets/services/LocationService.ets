import { geoLocationManager } from '@kit.LocationKit';
import { BusinessError } from '@kit.BasicServicesKit';
import { GatewayClient } from './GatewayClient';
import { GatewaySession, LocationFix, PlaceEntry, clamp } from './Models';
import { PlaceStore } from './PlaceStore';

const MIN_REPORT_INTERVAL_MS: number = 15000;
const IDLE_REPORT_INTERVAL_MS: number = 55000;
const HEARTBEAT_INTERVAL_MS: number = 300000;
const MIN_DISPLACEMENT_M: number = 25;

export class LocationService {
  private session: GatewaySession | null = null;
  private placeStore: PlaceStore | null = null;
  private places: PlaceEntry[] = [];
  private lastReportAt: number = 0;
  private lastLatitude: number = 0;
  private lastLongitude: number = 0;
  private lastAccuracy: number = 0;
  private lastAltitude: number | null = null;
  private lastSpeed: number = 0;
  private lastBearing: number = 0;
  private lastSource: string = '';
  private lastLocationTime: number = 0;
  private heartbeatHandle: number = -1;
  private continuous: boolean = false;
  private locationListenerId: number = -1;

  start(session: GatewaySession, placeStore: PlaceStore, places: PlaceEntry[],
        continuous: boolean): void {
    this.session = session;
    this.placeStore = placeStore;
    this.places = places;
    this.continuous = continuous;
    this.requestLocation();
    if (continuous) {
      this.startHeartbeat();
    }
  }

  stop(): void {
    this.stopHeartbeat();
    if (this.locationListenerId >= 0) {
      try {
        geoLocationManager.off('locationChange', this.locationListenerId);
      } catch (error) {
        // 静默
      }
      this.locationListenerId = -1;
    }
    this.session = null;
  }

  updatePlaces(places: PlaceEntry[]): void {
    this.places = places;
  }

  private requestLocation(): void {
    try {
      const request: geoLocationManager.CurrentLocationRequest = {
        priority: geoLocationManager.LocationRequestPriority.FIRST_FIX,
        scenario: geoLocationManager.LocationRequestScenario.UNSET,
        maxAccuracy: 0
      };
      geoLocationManager.getCurrentLocation(request, (err: BusinessError, location: geoLocationManager.Location): void => {
        if (err) {
          this.lastSource = '定位失败';
          return;
        }
        this.handleLocation(location);
      });
    } catch (error) {
      this.lastSource = '定位不可用';
    }
  }

  private handleLocation(location: geoLocationManager.Location): void {
    this.lastLatitude = location.latitude;
    this.lastLongitude = location.longitude;
    this.lastAccuracy = location.accuracy;
    this.lastAltitude = location.altitude;
    this.lastSpeed = location.speed;
    this.lastBearing = location.direction;
    this.lastLocationTime = Date.now();
    this.lastSource = 'GPS';

    const now: number = Date.now();
    const displacement: number = this.displacementFromLast();
    const shouldReport: boolean =
      now - this.lastReportAt >= MIN_REPORT_INTERVAL_MS &&
      (displacement >= MIN_DISPLACEMENT_M || now - this.lastReportAt >= IDLE_REPORT_INTERVAL_MS);

    if (shouldReport && this.session) {
      this.reportLocation();
      this.lastReportAt = now;
    }
  }

  private displacementFromLast(): number {
    if (this.lastLatitude === 0 || this.lastLongitude === 0) return MIN_DISPLACEMENT_M + 1;
    // 简化：使用经纬度差值估算
    const latDiff: number = Math.abs(this.lastLatitude - this.lastLatitude) * 111000;
    const lonDiff: number = Math.abs(this.lastLongitude - this.lastLongitude) * 111000 * Math.cos(this.lastLatitude * Math.PI / 180);
    return Math.sqrt(latDiff * latDiff + lonDiff * lonDiff);
  }

  private async reportLocation(): Promise<void> {
    if (!this.session) return;
    try {
      let label: string = '';
      let place: PlaceEntry | null = null;
      if (this.placeStore) {
        place = this.placeStore.match(this.places, this.lastLatitude, this.lastLongitude, this.lastAccuracy);
        if (place) label = place.name;
      }
      await GatewayClient.uploadLocation(
        this.session,
        this.lastLatitude,
        this.lastLongitude,
        this.lastAccuracy,
        this.lastAltitude,
        this.lastSpeed,
        this.lastBearing,
        this.lastLocationTime,
        label
      );
    } catch (error) {
      // 静默：位置上报失败不影响其他功能
    }
  }

  private startHeartbeat(): void {
    this.stopHeartbeat();
    this.heartbeatHandle = setInterval(() => {
      if (this.session) {
        GatewayClient.heartbeatLocation(this.session).catch(() => {});
      }
    }, HEARTBEAT_INTERVAL_MS);
  }

  private stopHeartbeat(): void {
    if (this.heartbeatHandle >= 0) {
      clearInterval(this.heartbeatHandle);
      this.heartbeatHandle = -1;
    }
  }

  async revoke(session: GatewaySession): Promise<void> {
    try {
      await GatewayClient.revokeLocation(session);
    } catch (error) {
      // 静默
    }
  }

  getLastLocation(): LocationFix | null {
    if (this.lastLatitude === 0) return null;
    return {
      latitude: this.lastLatitude,
      longitude: this.lastLongitude,
      accuracyMeters: this.lastAccuracy,
      altitudeMeters: this.lastAltitude,
      speedMetersPerSecond: this.lastSpeed,
      bearing: this.lastBearing,
      capturedAtMillis: this.lastLocationTime,
      source: this.lastSource
    };
  }
}