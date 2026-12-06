import { fileIo } from '@kit.CoreFileKit';
import { Context } from '@kit.AbilityKit';
import { PlaceEntry } from './Models';

const PLACES_FILE: string = 'companion_places.json';

export class PlaceStore {
  private context: Context;

  constructor(context: Context) {
    this.context = context;
  }

  async load(): Promise<PlaceEntry[]> {
    try {
      const path: string = `${this.context.filesDir}/${PLACES_FILE}`;
      const content: string = fileIo.readTextSync(path);
      const data: Object[] = JSON.parse(content) as Object[];
      return data.map((item: Object): PlaceEntry => {
        const obj: Record<string, Object> = item as Record<string, Object>;
        return {
          id: String(obj['id'] || ''),
          name: String(obj['name'] || ''),
          alias: String(obj['alias'] || ''),
          latitude: Number(obj['latitude'] || 0),
          longitude: Number(obj['longitude'] || 0),
          radius: Number(obj['radius'] || 100),
          parentId: String(obj['parentId'] || ''),
          createdAt: Number(obj['createdAt'] || Date.now())
        } as PlaceEntry;
      });
    } catch (error) {
      return [];
    }
  }

  async save(places: PlaceEntry[]): Promise<void> {
    try {
      const path: string = `${this.context.filesDir}/${PLACES_FILE}`;
      const content: string = JSON.stringify(places);
      const file: fileIo.File = fileIo.openSync(path, fileIo.OpenMode.CREATE | fileIo.OpenMode.WRITE_ONLY);
      fileIo.writeSync(file.fd, content);
      fileIo.closeSync(file);
    } catch (error) {
      // 静默
    }
  }

  add(places: PlaceEntry[], name: string, latitude: number, longitude: number,
      radius: number = 100): PlaceEntry[] {
    const entry: PlaceEntry = {
      id: `place_${Date.now()}_${Math.random().toString(36).slice(2, 8)}`,
      name: name.trim(),
      alias: '',
      latitude,
      longitude,
      radius,
      parentId: '',
      createdAt: Date.now()
    };
    const result: PlaceEntry[] = [];
    for (const p of places) result.push(p);
    result.push(entry);
    return result;
  }

  remove(places: PlaceEntry[], id: string): PlaceEntry[] {
    return places.filter((p: PlaceEntry): boolean => p.id !== id);
  }

  rename(places: PlaceEntry[], id: string, name: string): PlaceEntry[] {
    return places.map((p: PlaceEntry): PlaceEntry => {
      if (p.id === id) {
        const copy: PlaceEntry = {
          id: p.id, name: name.trim(), alias: p.alias,
          latitude: p.latitude, longitude: p.longitude,
          radius: p.radius, parentId: p.parentId, createdAt: p.createdAt
        };
        return copy;
      }
      return p;
    });
  }

  updateRadius(places: PlaceEntry[], id: string, radius: number): PlaceEntry[] {
    return places.map((p: PlaceEntry): PlaceEntry => {
      if (p.id === id) {
        const copy: PlaceEntry = {
          id: p.id, name: p.name, alias: p.alias,
          latitude: p.latitude, longitude: p.longitude,
          radius, parentId: p.parentId, createdAt: p.createdAt
        };
        return copy;
      }
      return p;
    });
  }

  updateAlias(places: PlaceEntry[], id: string, alias: string): PlaceEntry[] {
    return places.map((p: PlaceEntry): PlaceEntry => {
      if (p.id === id) {
        const copy: PlaceEntry = {
          id: p.id, name: p.name, alias: alias.trim(),
          latitude: p.latitude, longitude: p.longitude,
          radius: p.radius, parentId: p.parentId, createdAt: p.createdAt
        };
        return copy;
      }
      return p;
    });
  }

  updateParent(places: PlaceEntry[], id: string, parentId: string): PlaceEntry[] {
    return places.map((p: PlaceEntry): PlaceEntry => {
      if (p.id === id) {
        const copy: PlaceEntry = {
          id: p.id, name: p.name, alias: p.alias,
          latitude: p.latitude, longitude: p.longitude,
          radius: p.radius, parentId, createdAt: p.createdAt
        };
        return copy;
      }
      return p;
    });
  }

  match(places: PlaceEntry[], latitude: number, longitude: number,
        accuracyMeters: number): PlaceEntry | null {
    let best: PlaceEntry | null = null;
    let bestDistance: number = Infinity;
    for (const place of places) {
      const distance: number = haversine(latitude, longitude, place.latitude, place.longitude);
      if (distance <= place.radius + accuracyMeters && distance < bestDistance) {
        best = place;
        bestDistance = distance;
      }
    }
    return best;
  }
}

function haversine(lat1: number, lon1: number, lat2: number, lon2: number): number {
  const R: number = 6371000;
  const dLat: number = (lat2 - lat1) * Math.PI / 180;
  const dLon: number = (lon2 - lon1) * Math.PI / 180;
  const a: number = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
    Math.cos(lat1 * Math.PI / 180) * Math.cos(lat2 * Math.PI / 180) *
    Math.sin(dLon / 2) * Math.sin(dLon / 2);
  return R * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
}