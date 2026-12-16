<script lang="ts">
    type Pair = {min: number; max: number};
    export let name: string;
    export let value: Pair;
    export let min: number;
    export let max: number;
    export let step: number;
    export let disabled: boolean;
    export let commit: (pair: Pair) => Promise<void>;

    let track: HTMLDivElement;
    let draft: Pair | null = null;
    let anchor = 0;
    $: pair = draft ?? value;
    $: span = Math.max(max - min, Number.EPSILON);

    function position(event: PointerEvent) {
        const rect = track.getBoundingClientRect();
        const ratio = Math.max(0, Math.min(1, (event.clientX - rect.left) / rect.width));
        if (ratio === 1) return max;
        return Math.min(max, Number((min + Math.round(ratio * span / step) * step).toFixed(8)));
    }

    function start(event: PointerEvent) {
        if (disabled || event.button !== 0 || !event.isPrimary) return;
        track.setPointerCapture(event.pointerId);
        anchor = position(event) < (value.min + value.max) / 2 ? value.max : value.min;
        move(event);
    }

    function move(event: PointerEvent) {
        if (!track.hasPointerCapture(event.pointerId)) return;
        const x = position(event);
        draft = {min: Math.min(anchor, x), max: Math.max(anchor, x)};
    }

    async function finish(event: PointerEvent) {
        if (!draft || !track.hasPointerCapture(event.pointerId)) return;
        track.releasePointerCapture(event.pointerId);
        await commit(draft);
        draft = null;
    }
</script>

<div class="setting-label-line">
    <strong>{name}</strong>
    <output>{pair.min} ~ {pair.max}</output>
</div>
<div class="track" role="group" aria-label={name} bind:this={track}
     style:--lower={((pair.min - min) / span * 100) + "%"}
     style:--upper={((pair.max - min) / span * 100) + "%"}
     on:pointerdown={start} on:pointermove={move} on:pointerup={finish} on:pointercancel={() => draft = null}>
    <input type="range" aria-label={name + " minimum"} {disabled} {min} max={pair.max} {step} value={pair.min}
           style:left="var(--lower)" on:change={event => commit({...pair, min: event.currentTarget.valueAsNumber})} />
    <input type="range" aria-label={name + " maximum"} {disabled} min={pair.min} {max} {step} value={pair.max}
           style:left="var(--upper)" on:change={event => commit({...pair, max: event.currentTarget.valueAsNumber})} />
</div>

<style>
    .track {
        position: relative;
        margin: 0 7px;
        height: 18px;
        cursor: pointer;
        touch-action: none;
        background: linear-gradient(to right, var(--line-strong) var(--lower),
            var(--accent) var(--lower) var(--upper), var(--line-strong) var(--upper)) center / 100% 3px no-repeat;
    }

    input {
        position: absolute;
        top: 50%;
        transform: translate(-50%, -50%);
        width: 13px;
        height: 13px;
        margin: 0;
        border: 2px solid var(--surface-solid);
        border-radius: 50%;
        appearance: none;
        background: var(--accent);
        box-shadow: 0 2px 7px rgba(var(--accent-rgb), .38);
        pointer-events: none;
    }

    input::-webkit-slider-thumb { appearance: none; }
    input:focus-visible { outline: 2px solid var(--accent); outline-offset: 2px; }
</style>
