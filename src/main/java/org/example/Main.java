package org.example;

import org.cloudsimplus.brokers.DatacenterBroker;
import org.cloudsimplus.brokers.DatacenterBrokerSimple;
import org.cloudsimplus.builders.tables.CloudletsTableBuilder;
import org.cloudsimplus.cloudlets.Cloudlet;
import org.cloudsimplus.cloudlets.CloudletSimple;
import org.cloudsimplus.core.CloudSimPlus;
import org.cloudsimplus.datacenters.Datacenter;
import org.cloudsimplus.datacenters.DatacenterSimple;
import org.cloudsimplus.hosts.Host;
import org.cloudsimplus.hosts.HostSimple;
import org.cloudsimplus.power.models.PowerModelHostSimple;
import org.cloudsimplus.resources.Pe;
import org.cloudsimplus.resources.PeSimple;
import org.cloudsimplus.utilizationmodels.UtilizationModelFull;
import org.cloudsimplus.vms.Vm;
import org.cloudsimplus.vms.VmSimple;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.PrintWriter;
import java.util.*;
import java.util.stream.Collectors;

public class Main {

    private static final long RANDOM_SEED = 42L;

    private static final double HOST_MAX_POWER_WATT = 200.0;
    private static final double HOST_STATIC_POWER_WATT = 50.0;

    enum Algorithm {
        ROUND_ROBIN,
        LEAST_LOADED,
        WEIGHTED_ROUND_ROBIN
    }

    static class Scenario {
        String name;
        int hosts;
        int hostPes;
        int cloudlets;
        int[] vmMips;

        Scenario(String name, int hosts, int hostPes, int cloudlets, int[] vmMips) {
            this.name = name;
            this.hosts = hosts;
            this.hostPes = hostPes;
            this.cloudlets = cloudlets;
            this.vmMips = vmMips;
        }
    }

    static class ResultRow {
        String scenario;
        String algorithm;
        int cloudletCount;
        int vmCount;
        double makespan;
        double avgFinishTime;
        double avgExecTime;
        double throughput;
        double vmLoadStdDev;
        double vmTimeLoadStdDev;
        double totalEnergyKwh;

        ResultRow(
                String scenario,
                String algorithm,
                int cloudletCount,
                int vmCount,
                double makespan,
                double avgFinishTime,
                double avgExecTime,
                double throughput,
                double vmLoadStdDev,
                double vmTimeLoadStdDev,
                double totalEnergyKwh
        ) {
            this.scenario = scenario;
            this.algorithm = algorithm;
            this.cloudletCount = cloudletCount;
            this.vmCount = vmCount;
            this.makespan = makespan;
            this.avgFinishTime = avgFinishTime;
            this.avgExecTime = avgExecTime;
            this.throughput = throughput;
            this.vmLoadStdDev = vmLoadStdDev;
            this.vmTimeLoadStdDev = vmTimeLoadStdDev;
            this.totalEnergyKwh = totalEnergyKwh;
        }
    }

    public static void main(String[] args) throws FileNotFoundException {
        List<Scenario> scenarios = List.of(
                new Scenario(
                        "small",
                        1,
                        8,
                        20,
                        new int[]{800, 1000, 1500}
                ),
                new Scenario(
                        "large",
                        2,
                        8,
                        100,
                        new int[]{700, 900, 1100, 1300, 1600}
                ),
                new Scenario(
                        "heterogeneous",
                        2,
                        8,
                        100,
                        new int[]{500, 800, 1200, 1800, 2500}
                )
        );

        List<ResultRow> results = new ArrayList<>();

        for (Scenario scenario : scenarios) {
            for (Algorithm algorithm : Algorithm.values()) {
                ResultRow result = runExperiment(scenario, algorithm);
                results.add(result);
            }
        }

        saveResultsToCsv(results);

        System.out.println();
        System.out.println("=======================================");
        System.out.println("Zapisano wyniki do pliku: results/results.csv");
        System.out.println("=======================================");
    }

    private static ResultRow runExperiment(Scenario scenario, Algorithm algorithm) {
        System.out.println();
        System.out.println("Uruchamiam scenariusz: " + scenario.name + ", algorytm: " + algorithm);

        CloudSimPlus simulation = new CloudSimPlus();

        Datacenter datacenter = createDatacenter(simulation, scenario.hosts, scenario.hostPes);

        DatacenterBroker broker = new DatacenterBrokerSimple(simulation);

        List<Vm> vmList = createVms(scenario.vmMips);
        List<Cloudlet> cloudletList = createCloudlets(scenario.cloudlets);

        broker.submitVmList(vmList);
        bindCloudletsToVms(broker, cloudletList, vmList, algorithm);
        broker.submitCloudletList(cloudletList);

        simulation.start();

        List<Cloudlet> finishedCloudlets = broker.getCloudletFinishedList();
        finishedCloudlets.sort(Comparator.comparingLong(Cloudlet::getId));

        new CloudletsTableBuilder(finishedCloudlets).build();

        double makespan = calculateMakespan(finishedCloudlets);
        double avgFinishTime = calculateAverageFinishTime(finishedCloudlets);
        double avgExecTime = calculateAverageExecTime(finishedCloudlets);
        double throughput = calculateThroughput(finishedCloudlets, makespan);
        double vmLoadStdDev = calculateVmLoadStdDev(finishedCloudlets);
        double vmTimeLoadStdDev = calculateVmTimeLoadStdDev(finishedCloudlets);
        double totalEnergyKwh = calculateTotalEnergyKwh(datacenter);

        System.out.printf("Makespan:                      %.4f s%n", makespan);
        System.out.printf("Average finish time:           %.4f s%n", avgFinishTime);
        System.out.printf("Average execution time:        %.4f s%n", avgExecTime);
        System.out.printf("Throughput:                    %.4f task/s%n", throughput);
        System.out.printf("VM load std dev (MI):          %.4f%n", vmLoadStdDev);
        System.out.printf("VM time load std dev (s):      %.4f%n", vmTimeLoadStdDev);
        System.out.printf("Total energy consumption:      %.6f kWh%n", totalEnergyKwh);

        return new ResultRow(
                scenario.name,
                algorithm.name(),
                scenario.cloudlets,
                scenario.vmMips.length,
                makespan,
                avgFinishTime,
                avgExecTime,
                throughput,
                vmLoadStdDev,
                vmTimeLoadStdDev,
                totalEnergyKwh
        );
    }

    private static Datacenter createDatacenter(CloudSimPlus simulation, int hostCount, int hostPes) {
        List<Host> hostList = new ArrayList<>();

        for (int i = 0; i < hostCount; i++) {
            Host host = createHost(hostPes);
            host.enableUtilizationStats();
            hostList.add(host);
        }

        return new DatacenterSimple(simulation, hostList);
    }

    private static Host createHost(int hostPes) {
        List<Pe> peList = new ArrayList<>();

        for (int i = 0; i < hostPes; i++) {
            peList.add(new PeSimple(3000));
        }

        long ram = 32768;
        long bandwidth = 100000;
        long storage = 1_000_000;

        Host host = new HostSimple(ram, bandwidth, storage, peList);

        host.setPowerModel(new PowerModelHostSimple(HOST_MAX_POWER_WATT, HOST_STATIC_POWER_WATT));

        return host;
    }

    private static List<Vm> createVms(int[] vmMips) {
        List<Vm> vmList = new ArrayList<>();

        for (int mips : vmMips) {
            Vm vm = new VmSimple(mips, 2);
            vm.setRam(4096)
                    .setBw(10000)
                    .setSize(10000);
            vmList.add(vm);
        }

        return vmList;
    }

    private static List<Cloudlet> createCloudlets(int cloudletCount) {
        List<Cloudlet> cloudletList = new ArrayList<>();
        Random random = new Random(RANDOM_SEED);

        for (int i = 0; i < cloudletCount; i++) {
            long length = generateCloudletLength(random);

            Cloudlet cloudlet = new CloudletSimple(length, 1);
            cloudlet.setUtilizationModelCpu(new UtilizationModelFull())
                    .setSizes(1024);

            cloudletList.add(cloudlet);
        }

        return cloudletList;
    }

    private static long generateCloudletLength(Random random) {
        double mu = 9.0;
        double sigma = 0.8;
        double logNormal = Math.exp(mu + sigma * random.nextGaussian());
        return Math.max(1000L, Math.round(logNormal));
    }

    private static void bindCloudletsToVms(
            DatacenterBroker broker,
            List<Cloudlet> cloudletList,
            List<Vm> vmList,
            Algorithm algorithm
    ) {
        switch (algorithm) {
            case ROUND_ROBIN -> bindRoundRobin(broker, cloudletList, vmList);
            case LEAST_LOADED -> bindLeastLoaded(broker, cloudletList, vmList);
            case WEIGHTED_ROUND_ROBIN -> bindWeightedRoundRobin(broker, cloudletList, vmList);
        }
    }

    private static void bindRoundRobin(
            DatacenterBroker broker,
            List<Cloudlet> cloudletList,
            List<Vm> vmList
    ) {
        for (int i = 0; i < cloudletList.size(); i++) {
            broker.bindCloudletToVm(cloudletList.get(i), vmList.get(i % vmList.size()));
        }
    }

    private static void bindLeastLoaded(
            DatacenterBroker broker,
            List<Cloudlet> cloudletList,
            List<Vm> vmList
    ) {
        Map<Vm, Double> estimatedLoad = new HashMap<>();
        for (Vm vm : vmList) {
            estimatedLoad.put(vm, 0.0);
        }

        List<Cloudlet> sorted = cloudletList.stream()
                .sorted(Comparator.comparingLong(Cloudlet::getLength).reversed())
                .collect(Collectors.toList());

        for (Cloudlet cloudlet : sorted) {
            Vm best = null;
            double bestEft = Double.MAX_VALUE;

            for (Vm vm : vmList) {
                double eft = estimatedLoad.get(vm) + cloudlet.getLength() / vm.getMips();
                if (eft < bestEft) {
                    bestEft = eft;
                    best = vm;
                }
            }

            broker.bindCloudletToVm(cloudlet, best);
            estimatedLoad.merge(best, cloudlet.getLength() / best.getMips(), Double::sum);
        }
    }

    private static void bindWeightedRoundRobin(
            DatacenterBroker broker,
            List<Cloudlet> cloudletList,
            List<Vm> vmList
    ) {
        int minMips = vmList.stream().mapToInt(vm -> (int) vm.getMips()).min().orElse(1);
        List<Integer> weights = vmList.stream()
                .map(vm -> (int) Math.round(vm.getMips() / minMips))
                .collect(Collectors.toList());

        List<Vm> tokenList = new ArrayList<>();
        for (int i = 0; i < vmList.size(); i++) {
            for (int w = 0; w < weights.get(i); w++) {
                tokenList.add(vmList.get(i));
            }
        }

        for (int i = 0; i < cloudletList.size(); i++) {
            broker.bindCloudletToVm(cloudletList.get(i), tokenList.get(i % tokenList.size()));
        }
    }

    private static double calculateMakespan(List<Cloudlet> cloudlets) {
        return cloudlets.stream().mapToDouble(Cloudlet::getFinishTime).max().orElse(0.0);
    }

    private static double calculateAverageFinishTime(List<Cloudlet> cloudlets) {
        return cloudlets.stream().mapToDouble(Cloudlet::getFinishTime).average().orElse(0.0);
    }

    private static double calculateAverageExecTime(List<Cloudlet> cloudlets) {
        return cloudlets.stream()
                .mapToDouble(c -> c.getFinishTime() - c.getStartTime())
                .average().orElse(0.0);
    }

    private static double calculateThroughput(List<Cloudlet> cloudlets, double makespan) {
        return makespan == 0.0 ? 0.0 : cloudlets.size() / makespan;
    }

    private static double calculateVmLoadStdDev(List<Cloudlet> cloudlets) {
        Map<Long, Long> loads = new HashMap<>();
        for (Cloudlet c : cloudlets) {
            loads.merge(c.getVm().getId(), c.getLength(), Long::sum);
        }
        double avg = loads.values().stream().mapToLong(Long::longValue).average().orElse(0.0);
        double variance = loads.values().stream()
                .mapToDouble(v -> Math.pow(v - avg, 2)).average().orElse(0.0);
        return Math.sqrt(variance);
    }

    private static double calculateVmTimeLoadStdDev(List<Cloudlet> cloudlets) {
        Map<Long, Double> loads = new HashMap<>();
        for (Cloudlet c : cloudlets) {
            double t = c.getLength() / c.getVm().getMips();
            loads.merge(c.getVm().getId(), t, Double::sum);
        }
        double avg = loads.values().stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
        double variance = loads.values().stream()
                .mapToDouble(v -> Math.pow(v - avg, 2)).average().orElse(0.0);
        return Math.sqrt(variance);
    }

    private static double calculateTotalEnergyKwh(Datacenter datacenter) {
        return datacenter.getHostList().stream()
                .mapToDouble(host -> {
                    double meanCpuUtilization = host.getCpuUtilizationStats().getMean();
                    double power = HOST_STATIC_POWER_WATT
                            + meanCpuUtilization * (HOST_MAX_POWER_WATT - HOST_STATIC_POWER_WATT);
                    return power * host.getTotalUpTime();
                })
                .sum() / 3_600_000.0;
    }

    private static void saveResultsToCsv(List<ResultRow> results) throws FileNotFoundException {
        File directory = new File("results");
        if (!directory.exists()) {
            directory.mkdirs();
        }

        try (PrintWriter writer = new PrintWriter(new File(directory, "results.csv"))) {
            writer.println("scenario,algorithm,cloudlets,vm_count,makespan,avg_finish_time,avg_exec_time,throughput,vm_load_stddev,vm_time_load_stddev,total_energy_kwh");
            for (ResultRow r : results) {
                writer.printf(
                        Locale.US,
                        "%s,%s,%d,%d,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.6f%n",
                        r.scenario, r.algorithm, r.cloudletCount, r.vmCount,
                        r.makespan, r.avgFinishTime, r.avgExecTime, r.throughput,
                        r.vmLoadStdDev, r.vmTimeLoadStdDev, r.totalEnergyKwh
                );
            }
        }
    }
}