package adminui

import (
	"fmt"

	"github.com/weudbiend/jarvis/backend/internal/store"
)

// chart is a pre-computed bar chart of daily spend.
//
// One series over time, so: bars, no legend (the heading names the series), a
// single hue, a recessive baseline, and labels only where they carry
// information — the peak and the ends. Geometry is computed here so the template
// stays a template.
type chart struct {
	Width    float64
	Height   float64
	Bars     []bar
	MaxLabel string
	Baseline float64
	Empty    bool
}

type bar struct {
	X       float64
	Y       float64
	Width   float64
	Height  float64
	Tooltip string
	// Set on the tallest bar only: a value on every bar is noise.
	Label  string
	LabelX float64
	LabelY float64
	// The ends of the range get a date, the rest do not.
	AxisLabel string
	AxisX     float64
}

const (
	chartWidth   = 720.0
	chartHeight  = 170.0
	chartPadding = 14.0
	axisHeight   = 18.0
	barGap       = 2.0 // the surface gap that keeps adjacent bars separate
	minBarHeight = 2.0
)

func buildChart(series []store.DailyUsage) chart {
	plotHeight := chartHeight - axisHeight - chartPadding
	baseline := chartHeight - axisHeight

	result := chart{Width: chartWidth, Height: chartHeight, Baseline: baseline}
	if len(series) == 0 {
		result.Empty = true
		return result
	}

	peak := 0.0
	peakIndex := 0
	for index, entry := range series {
		if entry.CostUSD > peak {
			peak = entry.CostUSD
			peakIndex = index
		}
	}
	result.MaxLabel = formatUSD(peak)
	if peak <= 0 {
		// Nothing spent yet: draw the empty frame rather than dividing by zero.
		result.Empty = true
	}

	slot := chartWidth / float64(len(series))
	barWidth := slot - barGap
	if barWidth < 3 {
		barWidth = 3
	}

	for index, entry := range series {
		height := minBarHeight
		if peak > 0 {
			height = entry.CostUSD / peak * plotHeight
			if height < minBarHeight {
				height = minBarHeight
			}
		}
		x := float64(index)*slot + barGap/2

		current := bar{
			X:      x,
			Y:      baseline - height,
			Width:  barWidth,
			Height: height,
			Tooltip: fmt.Sprintf("%s — %s, %d requests, %s tokens",
				entry.Day.Format("2 Jan"),
				formatUSD(entry.CostUSD),
				entry.Requests,
				formatCount(entry.Tokens)),
		}
		if index == peakIndex && peak > 0 {
			current.Label = formatUSD(entry.CostUSD)
			current.LabelX = x + barWidth/2
			current.LabelY = baseline - height - 6
		}
		if index == 0 || index == len(series)-1 {
			current.AxisLabel = entry.Day.Format("2 Jan")
			current.AxisX = x + barWidth/2
		}
		result.Bars = append(result.Bars, current)
	}
	return result
}

func formatUSD(value float64) string {
	switch {
	case value == 0:
		return "$0"
	case value < 0.01:
		return fmt.Sprintf("$%.4f", value)
	case value < 1:
		return fmt.Sprintf("$%.3f", value)
	default:
		return fmt.Sprintf("$%.2f", value)
	}
}

func formatCount(value int64) string {
	switch {
	case value >= 1_000_000:
		return fmt.Sprintf("%.1fM", float64(value)/1_000_000)
	case value >= 1_000:
		return fmt.Sprintf("%.1fk", float64(value)/1_000)
	default:
		return fmt.Sprintf("%d", value)
	}
}
