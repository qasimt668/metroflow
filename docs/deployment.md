# Deployment scope

MetroFlow 0.5 is an offline planning-language prototype. OOP configures a model;
it does not turn the interpreter into a live dispatch controller. The synthetic
regression suite checks language behavior, resource constraints and accounting,
including 100 concurrent bus trips and 10000 riders. It does not establish
real-city throughput, forecast accuracy or operational safety.

Current limits include one same-day scenario, one explicit passenger transfer,
fixed travel per segment, abstract depot/repositioning travel, single-use spares,
aggregate boarding/alighting, bypasses without road routing, and in-memory logs.
A standalone replay dashboard and local editable Studio GUI are supplied; live
data imports are not implemented. Studio random demand is synthetic, not a forecast.

Before operator use, work remains on GTFS/NeTEx and GTFS-RT/SIRI data integration,
operating days/timezones/holidays, journey planning, calibrated station geometry
and flows, vehicle compatibility/charging/maintenance, driver duties, stranded
rider recovery, scalable indexed/streaming state, real-data validation and uncertainty,
policy versioning/audit, authentication and operational monitoring/recovery.
Live integrations require explicit operator control and validated failure behavior.

Demand, rates, capacities and priorities need local measured inputs. MetroFlow
assumes no uniform bus usage rate across European countries or cities.
