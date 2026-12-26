export interface Size {
    width: number;
    height: number;
}

export interface Point {
    x: number;
    y: number;
}

export interface Rect extends Point, Size {}

export interface GameSnapshot {
    video: Rect | null;
    source: Size;
    viewport: Size;
    video_focused: boolean;
    document_focused: boolean;
    visibility: string;
    disconnected: boolean;
    other_device?: boolean;
    video_frames?: number | null;
    click_on_video: boolean;
    device_scale?: number;
    reader_visible?: boolean;
}

export interface FrameStats {
    fps: number;
    longest_gap_ms: number;
    last_frame_at: number;
    frame_count: number;
    width: number;
    height: number;
}

export interface PixelSample {
    at: number;
    sequence: number;
    pixels: readonly number[];
}

export interface ScreenPort {
    stats(): Promise<FrameStats>;
    sample(after_sequence?: number, after_at?: number): Promise<PixelSample | null>;
}

export interface GamePort {
    inspect(point?: Point): Promise<GameSnapshot>;
}

export interface KeyDefinition {
    name: string;
    code: string;
    key: string;
    windowsVirtualKeyCode: number;
    modifiers: number;
    dangerous: boolean;
}

export interface InputPort {
    key_down(key: KeyDefinition): Promise<void>;
    key_up(key: KeyDefinition): Promise<void>;
    mouse_move(point: Point): Promise<void>;
    mouse_down(point: Point, count?: 1 | 2): Promise<void>;
    mouse_up(point: Point, count?: 1 | 2): Promise<void>;
}

export interface Clock {
    now(): number;
    wait(ms: number): Promise<void>;
}
